package ir.atieh.formocr.pipeline.training

import android.content.Context
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.net.AccountStore
import ir.atieh.formocr.net.GitHubApi
import ir.atieh.formocr.net.Http
import ir.atieh.formocr.net.Retry
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Delivers a newly trained model to a phone that never installs a new APK.
 *
 * ## The order of operations, and why none of it is skippable
 *
 * 1. **read the catalogue** (`model_index.json` on the `models-latest` release);
 * 2. **compare versions** with what the registry has in production;
 * 3. **download** the zip the catalogue names (streamed to cache, size checked);
 * 4. **verify SHA-256** — the download is only a candidate until the digest the
 *    publisher declared matches the bytes on disk;
 * 5. **open the zip** and read `model.onnx` / `charset.txt` / `model_card.json`;
 * 6. **verify with ONNX Runtime** (`OnnxInspector`: contract + a real forward
 *    pass on this phone) — the same gate a hand-picked file must pass;
 * 7. **install as TRIAL** into the registry (the previous model keeps working);
 * 8. **try to promote** with the existing gate (CER, test-sample count, no
 *    regression against the model in production).  A model that the gate refuses
 *    stays installed but inactive, and the screen says why;
 * 9. **reload the reader**; if the new model fails to load, the previous
 *    production model is put back and reported — never a phone without a reader.
 *
 * ## Offline
 *
 * Nothing here runs by itself.  The user presses «بررسی به‌روزرسانی» (or the app
 * offers it once per launch when an account is configured), the download needs a
 * network, and every failure leaves the installed model untouched.  The OCR
 * pipeline keeps using whatever is in production, which is either the model the
 * app shipped with or the last one that passed this gate.
 */
class ModelUpdater(private val context: Context) {

    private val root: File = File(context.filesDir, ModelStore.DIR)

    private val app: FormOcrApp get() = context.applicationContext as FormOcrApp

    data class Step(val name: String, val detail: String)

    /** Result of asking GitHub whether there is something newer. */
    data class Check(
        val latest: ModelIndex.Entry?,
        val installed: ModelCard?,
        val updateAvailable: Boolean,
        val messageFa: String,
        val steps: List<Step>
    )

    sealed class Outcome {
        data class Installed(
            val card: ModelCard,
            val promoted: Boolean,
            val reasonsFa: List<String>,
            val steps: List<Step>
        ) : Outcome()

        data class Failed(val messageFa: String, val steps: List<Step>) : Outcome()
    }

    fun installed(category: ModelCategory = ModelCategory.TEXT): ModelCard? =
        runCatching { ModelStore.load(root).production(category) }.getOrNull()

    /**
     * Fetches and parses the catalogue.  Blocking; call from IO.
     *
     * A public repository needs no token; a private one needs the token the user
     * configured, which is why the account is loaded here rather than passed in.
     */
    fun check(
        category: ModelCategory = ModelCategory.TEXT,
        retry: Retry = Retry(attempts = 2)
    ): Result<Check> {
        val account = AccountStore.load(context)
        if (!account.configured) {
            return Result.failure(
                IllegalStateException("برای بررسی به‌روزرسانی، اول نام مخزن GitHub را در تنظیمات وارد کنید.")
            )
        }
        val steps = ArrayList<Step>()
        val assets = GitHubApi.releaseAssets(account, retry).getOrElse { t ->
            return Result.failure(t)
        }
        val indexAsset = assets.firstOrNull { it.name == GitHubApi.INDEX_ASSET }
            ?: return Result.failure(
                IllegalStateException(
                    "در نسخهٔ ${GitHubApi.MODELS_TAG} فایل ${GitHubApi.INDEX_ASSET} نیست؛ " +
                        "بدون آن نمی‌دانیم کدام مدل تأیید شده است."
                )
            )
        steps += Step("فهرست مدل‌ها", indexAsset.name + " (" + indexAsset.size / 1024 + " کیلوبایت)")

        val indexFile = File(context.cacheDir, "model_index.json")
        val fetch = retry.download { Http.download(indexAsset.url, indexFile, GitHubApi.headers(account)) }
        if (!fetch.ok) {
            return Result.failure(
                IllegalStateException("دریافت فهرست مدل‌ها با کد ${fetch.code} ناموفق بود.")
            )
        }
        val catalogue = ModelIndex.parse(indexFile.readText(Charsets.UTF_8))
        steps += Step("فهرست مدل‌ها", "${catalogue.models.size} مدل، کانال ${catalogue.channel}")
        if (catalogue.problems.isNotEmpty()) {
            return Result.failure(
                IllegalStateException("فهرست مدل‌ها معتبر نیست: " + catalogue.problems.joinToString(" "))
            )
        }
        val latest = catalogue.forCategory(category)
            ?: return Result.failure(
                IllegalStateException("فهرست هیچ مدلی برای دستهٔ «${category.labelFa}» ندارد.")
            )
        val installed = installed(category)
        val update = ModelIndex.isNewer(latest, installed)
        steps += Step(
            "مقایسهٔ نسخه",
            "نصب‌شده: ${installed?.version ?: "—"} · منتشرشده: ${latest.version}"
        )
        return Result.success(
            Check(
                latest = latest,
                installed = installed,
                updateAvailable = update,
                messageFa = if (update) {
                    "نسخهٔ تازه‌ای از مدل «${category.labelFa}» هست: ${latest.summaryFa()}"
                } else {
                    "مدل «${category.labelFa}» به‌روز است (${installed?.version ?: "—"})."
                },
                steps = steps
            )
        )
    }

    /**
     * Downloads, verifies and installs [entry].  Blocking; call from IO.
     *
     * Every early return leaves the previous model in place — that is the whole
     * point of the ordering above.
     */
    fun install(
        entry: ModelIndex.Entry,
        onStep: (Step) -> Unit = {},
        retry: Retry = Retry(attempts = 3)
    ): Outcome {
        val steps = ArrayList<Step>()
        fun step(name: String, detail: String) {
            steps += Step(name, detail)
            onStep(Step(name, detail))
            AppLog.add("مدل: $name — $detail")
        }
        val account = AccountStore.load(context)
        val work = File(context.cacheDir, "model-update-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val zip = File(work, entry.file.ifBlank { "model.zip" })
            step("دانلود", "در جریان… (${entry.size / 1024} کیلوبایت)")
            val download = retry.download { Http.download(entry.url, zip, GitHubApi.headers(account)) }
            if (!download.ok) {
                return Outcome.Failed("دانلود مدل با کد ${download.code} ناموفق بود.", steps)
            }
            if (entry.size > 0 && zip.length() != entry.size) {
                return Outcome.Failed(
                    "اندازهٔ فایل دانلودشده (${zip.length()} بایت) با فهرست (${entry.size}) نمی‌خواند؛ " +
                        "دانلود ناقص است و نصب انجام نشد.",
                    steps
                )
            }
            step("دانلود", "${zip.length() / 1024} کیلوبایت")

            step("اثر انگشت", "در حال بررسی SHA-256…")
            if (!Sha256.matches(zip, entry.sha256)) {
                val actual = Sha256.of(zip)
                return Outcome.Failed(
                    "اثر انگشت فایل دانلودشده با فهرست نمی‌خواند (${actual.take(16)}… در برابر " +
                        "${entry.sha256.take(16)}…). فایل نصب نشد.",
                    steps
                )
            }
            step("اثر انگشت", "تأیید شد (${entry.sha256.take(16)}…)")

            // ---- unpack -----------------------------------------------------
            val files = unpack(zip, work)
            val onnx = files.filter { it.name.endsWith(".onnx", true) }.maxByOrNull { it.length() }
                ?: return Outcome.Failed(
                    "در بستهٔ مدل هیچ فایل .onnx نیست: " +
                        files.joinToString("، ") { it.name }.take(300),
                    steps
                )
            val charset = files.firstOrNull {
                it.name.endsWith(".txt", true) &&
                    (it.name.contains("charset", true) || it.name.contains("vocab", true))
            } ?: files.firstOrNull { it.name.endsWith(".txt", true) }
            val cardFile = files.firstOrNull { it.name.equals("model_card.json", true) }
            step("باز کردن بسته", "${files.size} فایل، گراف ${onnx.name}")

            // ---- verify with ONNX Runtime -----------------------------------
            step("بررسی گراف", "در حال خواندن با ONNX Runtime…")
            val graph = OnnxInspector.parse(onnx)
                ?: return Outcome.Failed("گراف ONNX خوانده نشد؛ فایل ناقص یا نامعتبر است.", steps)
            val charsetLines = charset?.let { f ->
                f.readLines().map { it.trimEnd('\r') }.filter { it.isNotEmpty() || it == " " }
            }
            val report = OnnxInspector.verify(graph, onnx, charsetLines)
            if (!report.ok) {
                return Outcome.Failed(
                    report.structureErrorFa ?: report.runErrorFa ?: "مدل قابل استفاده نیست",
                    steps
                )
            }
            step(
                "اجرای آزمایشی",
                "${report.outputFrames} فریم، ${report.outputClasses} کلاس، ${report.latencyMs} میلی‌ثانیه"
            )

            // ---- install as a trial ----------------------------------------
            val parsed = ModelStore.fromCardText(
                runCatching { cardFile?.readText() ?: "" }.getOrElse { "" },
                fallbackName = onnx.nameWithoutExtension
            )
            val version = entry.version.ifBlank { parsed.version }
            val id = "remote-${entry.category.key}-${entry.sha256.take(12)}"
            val card = parsed.copy(
                id = id,
                name = parsed.name.ifBlank { "مدل ${entry.category.labelFa} $version" },
                category = entry.category,
                version = version,
                trainedAt = if (entry.trainedAt > 0) entry.trainedAt else parsed.trainedAt,
                sampleCount = if (entry.samples > 0) entry.samples else parsed.sampleCount,
                // The catalogue's numbers are the published evaluation, and they
                // are what the gate must judge; the card's own metrics are used
                // only where the catalogue is silent.
                metrics = entry.metrics + parsed.metrics.filterKeys { it !in entry.metrics },
                file = "$id.onnx",
                charsetFile = charset?.let { "$id.charset.txt" },
                status = ModelStatus.TRIAL,
                notes = "از ${GitHubApi.MODELS_TAG} دریافت شد. " + report.notesFa.joinToString(" · ")
            )
            val next = ModelStore.install(root, ModelStore.load(root), card, onnx, charset)
            step("نصب", "«${card.name}» به‌صورت آزمایشی نصب شد")

            // ---- try to promote --------------------------------------------
            val decision = RegistryOps.promote(next, card.id)
            return when (decision) {
                is PromotionOutcome.Promoted -> {
                    ModelStore.update(root, decision.state)
                    val active = runCatching { app.engine().reloadTextReader() }
                        .getOrElse { "خطا: " + it.message }
                    if (active.contains("خطا") || active.contains("ناموفق")) {
                        // The reader could not load the new file: put the old one
                        // back before telling anybody the update succeeded.
                        val restored = restore(next, entry.category)
                        return Outcome.Failed(
                            "مدل دانلود و تأیید شد، ولی خوانندهٔ OCR آن را بالا نیاورد؛ " +
                                "نسخهٔ قبلی («${restored}») برگردانده شد.",
                            steps
                        )
                    }
                    step("فعال‌سازی", "خواننده: $active")
                    // The gate is what said "yes"; the numbers that made it say
                    // so are already in the card and shown on the model screen.
                    Outcome.Installed(
                        card,
                        true,
                        listOf("دروازهٔ ارتقا پذیرفت: ${card.summaryFa()}"),
                        steps
                    )
                }
                is PromotionOutcome.Blocked -> {
                    ModelStore.update(root, next)
                    step("فعال‌سازی", "دروازهٔ ارتقا نپذیرفت؛ مدل آزمایشی ماند")
                    Outcome.Installed(card, false, decision.decision.reasonsFa, steps)
                }
            }
        } catch (t: Throwable) {
            AppLog.add("مدل: به‌روزرسانی ناموفق", t)
            return Outcome.Failed("به‌روزرسانی مدل ناموفق بود: ${t.message ?: t.javaClass.simpleName}", steps)
        } finally {
            work.deleteRecursively()
        }
    }

    /** Puts the newest non-current production model of [category] back in place. */
    private fun restore(state: RegistryState, category: ModelCategory): String {
        val outcome = RegistryOps.rollback(state, category)
        if (outcome is RollbackOutcome.RolledBack) {
            ModelStore.update(root, outcome.state)
            runCatching { app.engine().reloadTextReader() }
            return outcome.card.name
        }
        return "—"
    }

    /**
     * Extracts entries to flat file names inside [into].
     *
     * Flat on purpose: the phone only needs the graph, the charset and the card,
     * and flattening removes the classic zip-slip path (`../../…`) as a class
     * instead of as a check.  Entries whose name would escape are skipped.
     */
    private fun unpack(zip: File, into: File): List<File> {
        val out = ArrayList<File>()
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (!entry.isDirectory) {
                    val name = entry.name.substringAfterLast('/')
                    if (name.isNotBlank() && !name.contains("..") && !name.startsWith("/")) {
                        val target = File(into, name)
                        if (target.canonicalPath.startsWith(into.canonicalPath + File.separator)) {
                            target.outputStream().use { input.copyTo(it) }
                            out += target
                        }
                    }
                }
                input.closeEntry()
            }
        }
        return out
    }
}
