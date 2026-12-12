package ir.atieh.formocr.pipeline.training

import android.content.Context
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.net.AccountStore
import ir.atieh.formocr.net.GitHubApi
import ir.atieh.formocr.net.Retry
import java.io.File

/**
 * Exports the collected dataset, uploads it to the configured repository and
 * asks GitHub Actions to train on it.
 *
 * ## The three promises this class keeps
 *
 * 1. **Nothing local is deleted.**  The zip is written into the cache and the
 *    samples stay in the app's database and files exactly where they were.  An
 *    upload that fails leaves the phone able to retry, with everything intact.
 * 2. **One upload per dataset.**  The zip's SHA-256 is its identity: it names the
 *    file in the repository (`training/inbox/<hash>.zip`) and is written into
 *    the persisted state, so pressing the button twice — or three days later with
 *    nothing new collected — does not commit a duplicate and does not start a
 *    second training run.
 * 3. **No silent failure.**  Every step is reported as it happens, the HTTP
 *    status and GitHub's own message are kept in the log, and the state file
 *    records what was attempted and how it ended.
 */
class DatasetUploader(private val context: Context) {

    /** What the phone remembers about the last upload. Written after each try. */
    data class State(
        val hash: String = "",
        val zipName: String = "",
        val zipBytes: Long = 0,
        val uploadedAt: Long = 0,
        val commitPath: String = "",
        val dispatchedAt: Long = 0,
        val attempts: Int = 0,
        val lastError: String = "",
        val lastAppVersion: String = ""
    ) {
        val uploaded: Boolean get() = uploadedAt > 0 && commitPath.isNotBlank()

        fun describeFa(): String = when {
            uploaded && dispatchedAt > 0 ->
                "آخرین بارگذاری: ${stamp(uploadedAt)} · آموزش در GitHub شروع شد (${stamp(dispatchedAt)})"
            uploaded -> "آخرین بارگذاری: ${stamp(uploadedAt)} · آموزش هنوز شروع نشده"
            attempts == 0 -> "هنوز هیچ مجموعه‌ای بارگذاری نشده است."
            else -> "آخرین تلاش ناموفق بود: $lastError"
        }

        private fun stamp(millis: Long): String {
            val date = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.US)
            return date.format(java.util.Date(millis))
        }
    }

    /** One step of the upload, for the progress card. */
    data class Step(val name: String, val detail: String, val done: Boolean = false)

    sealed class Outcome {
        data class Done(val state: State, val steps: List<Step>) : Outcome()
        data class Failed(val messageFa: String, val state: State, val steps: List<Step>) : Outcome()
    }

    private val stateFile = File(context.filesDir, "training/upload_state.json")

    fun state(): State = runCatching {
        if (!stateFile.isFile) return@runCatching State()
        val o = Json.parseObjectOrEmpty(stateFile.readText(Charsets.UTF_8))
        State(
            hash = o.str("hash").orEmpty(),
            zipName = o.str("zip_name").orEmpty(),
            zipBytes = o.long("zip_bytes") ?: 0L,
            uploadedAt = o.long("uploaded_at") ?: 0L,
            commitPath = o.str("commit_path").orEmpty(),
            dispatchedAt = o.long("dispatched_at") ?: 0L,
            attempts = o.int("attempts") ?: 0,
            lastError = o.str("last_error").orEmpty(),
            lastAppVersion = o.str("app_version").orEmpty()
        )
    }.getOrDefault(State())

    private fun persist(state: State) {
        runCatching {
            stateFile.parentFile?.mkdirs()
            stateFile.writeText(
                Json.write(
                    Json.obj(
                        "hash" to state.hash,
                        "zip_name" to state.zipName,
                        "zip_bytes" to state.zipBytes,
                        "uploaded_at" to state.uploadedAt,
                        "commit_path" to state.commitPath,
                        "dispatched_at" to state.dispatchedAt,
                        "attempts" to state.attempts,
                        "last_error" to state.lastError,
                        "app_version" to state.lastAppVersion
                    )
                ),
                Charsets.UTF_8
            )
        }.onFailure { t -> AppLog.add("آپلود: ثبت وضعیت ناموفق", t) }
    }

    /**
     * Runs the whole lane. Blocking; call it from `Dispatchers.IO`.
     *
     * @param bytesOf the crop loader, injected so the export stays testable.
     */
    fun upload(
        result: DatasetBuilder.Result,
        appVersion: String,
        bytesOf: (TrainingSample) -> ByteArray?,
        onStep: (Step) -> Unit = {}
    ): Outcome {
        val steps = ArrayList<Step>()
        fun step(name: String, detail: String) {
            steps += Step(name, detail, done = true)
            onStep(Step(name, detail, done = true))
            AppLog.add("آپلود: $name — $detail")
        }

        val account = AccountStore.load(context)
        if (!account.configured) {
            return Outcome.Failed(
                "برای بارگذاری مجموعه، اول در «تنظیمات ← همگام‌سازی آموزش» نام مخزن GitHub را وارد کنید. " +
                    "بدون آن، نمونه‌ها فقط روی همین گوشی می‌مانند و چیزی جایی فرستاده نمی‌شود.",
                state(),
                steps
            )
        }
        if (!account.canWrite) {
            return Outcome.Failed(
                "توکن GitHub وارد نشده است. بارگذاری به توکنی با مجوز Contents و Actions روی مخزن " +
                    "${account.slug} نیاز دارد؛ توکن در برنامه رمزنگاری‌شده ذخیره می‌شود.",
                state(),
                steps
            )
        }

        // ---- 1. export ----------------------------------------------------
        var zip: File? = null
        try {
            val tmp = File(context.cacheDir, "upload-${System.currentTimeMillis()}.zip")
            val summary = DatasetExporter.export(
                out = tmp,
                result = result,
                appVersion = appVersion,
                bytesOf = bytesOf
            )
            zip = tmp
            step("برون‌بری مجموعه", "${summary.samples} تصویر، ${summary.zipBytes / 1024} کیلوبایت")
        } catch (t: Throwable) {
            AppLog.add("آپلود: ساخت بستهٔ زیپ ناموفق", t)
            return Outcome.Failed(
                "ساخت بستهٔ مجموعه ناموفق بود: ${t.message ?: t.javaClass.simpleName}",
                state(), steps
            )
        }

        val hash = Sha256.of(zip)
        val previous = state()
        if (previous.hash == hash && previous.uploaded) {
            step("بررسی تکراری", "همین مجموعه قبلاً بارگذاری شده است (${hash.take(12)}…)")
            zip.delete()
            return Outcome.Done(
                previous.copy(lastAppVersion = appVersion),
                steps + Step("پایان", "بارگذاری تکراری انجام نشد", true)
            )
        }

        // ---- 2. upload ----------------------------------------------------
        val retry = Retry(attempts = 3)
        val uploaded = GitHubApi.uploadDataset(account, zip, hash, appVersion, retry)
        var state = previous.copy(
            hash = hash,
            zipName = zip.name,
            zipBytes = zip.length(),
            attempts = previous.attempts + 1,
            lastAppVersion = appVersion
        )
        when (uploaded) {
            is GitHubApi.UploadResult.Failed -> {
                state = state.copy(lastError = uploaded.messageFa)
                persist(state)
                zip.delete()
                AppLog.add("آپلود: ناموفق — ${uploaded.detail.ifBlank { uploaded.messageFa }}")
                return Outcome.Failed(uploaded.messageFa, state, steps)
            }
            is GitHubApi.UploadResult.AlreadyThere -> {
                step("بارگذاری", "این فایل از قبل در مخزن بود؛ دوباره فرستاده نشد")
                state = state.copy(uploadedAt = System.currentTimeMillis(), commitPath = uploaded.path)
            }
            is GitHubApi.UploadResult.Uploaded -> {
                step("بارگذاری", "در ${account.slug} ثبت شد: ${uploaded.path}")
                state = state.copy(uploadedAt = System.currentTimeMillis(), commitPath = uploaded.path)
            }
        }
        persist(state)
        zip.delete()

        // ---- 3. start the training run ------------------------------------
        val dispatched = GitHubApi.dispatchTraining(account, state.commitPath, hash, retry)
        return when (dispatched) {
            is GitHubApi.UploadResult.Failed -> {
                val withError = state.copy(lastError = dispatched.messageFa)
                persist(withError)
                // The dataset *is* in the repository; only the trigger failed, and
                // saying so is what lets the user ask for a retry instead of
                // wondering whether the samples were lost.
                Outcome.Failed(
                    "مجموعه بارگذاری شد، ولی اجرای آموزش شروع نشد: ${dispatched.messageFa}",
                    withError,
                    steps
                )
            }
            else -> {
                val done = state.copy(dispatchedAt = System.currentTimeMillis(), lastError = "")
                persist(done)
                step("شروع آموزش", "گردش‌کار ${GitHubApi.TRAIN_WORKFLOW} در ${account.slug} اجرا شد")
                Outcome.Done(done, steps + Step("پایان", "منتظر پایان آموزش در GitHub باشید", true))
            }
        }
    }

    /**
     * Is the device able to upload at all?
     *
     * Used by the UI to disable the button with a reason instead of letting the
     * user press it and read a network error.
     */
    fun readiness(): Pair<Boolean, String> {
        val account = AccountStore.load(context)
        return when {
            !account.configured ->
                false to "مخزن GitHub در تنظیمات وارد نشده است."
            !account.canWrite ->
                false to "توکن GitHub وارد نشده است."
            else -> true to "آمادهٔ بارگذاری به ${account.slug}"
        }
    }

    /** Only used by the diagnostics screen, to prove nothing else is hit. */
    fun endpointHint(): String = GitHubApi.API
}
