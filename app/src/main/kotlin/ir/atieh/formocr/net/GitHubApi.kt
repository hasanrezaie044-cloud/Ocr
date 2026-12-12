package ir.atieh.formocr.net

import android.util.Base64
import ir.atieh.formocr.pipeline.training.Json
import ir.atieh.formocr.pipeline.training.obj
import ir.atieh.formocr.pipeline.training.str
import ir.atieh.formocr.pipeline.training.int
import ir.atieh.formocr.pipeline.training.list
import ir.atieh.formocr.pipeline.training.long
import java.io.File

/**
 * The four GitHub operations the app needs, and nothing else.
 *
 * | operation | endpoint | why |
 * |---|---|---|
 * | does this dataset already exist? | `GET /contents/<path>` | dedupe by content hash |
 * | upload a dataset | `PUT /contents/<path>` | commit the zip into `training/inbox/` |
 * | start training | `POST /actions/workflows/ocr-train.yml/dispatches` | the run that trains, gates and publishes |
 * | read the model catalogue | `GET /releases/tags/models-latest` | `model_index.json` |
 *
 * ## Authentication
 *
 * No token is compiled into the APK.  The user pastes a **fine-grained** token
 * (`Contents: read/write`, `Actions: read/write`, `Metadata: read`) in Settings;
 * it is stored with an Android-Keystore AES-GCM key (see [AccountStore]) and is
 * only ever put in the `Authorization` header of requests to `api.github.com`.
 * Without a token the app can still *read* a public repository's releases (model
 * delivery works for a public repo), but uploading refuses with an explanation
 * rather than sending samples anywhere anonymously.
 */
object GitHubApi {

    const val API = "https://api.github.com"
    const val TRAIN_WORKFLOW = "ocr-train.yml"
    const val INDEX_ASSET = "model_index.json"
    const val MODELS_TAG = "models-latest"

    /** Where a dataset lands inside the repository. */
    fun datasetPath(hash: String): String = "training/inbox/${hash.take(32)}.zip"

    data class Account(
        val owner: String,
        val repo: String,
        /** Never logged, never shown back, never written to a file in clear. */
        val token: String?,
        val branch: String = "main"
    ) {
        val configured: Boolean get() = owner.isNotBlank() && repo.isNotBlank()
        val canWrite: Boolean get() = configured && !token.isNullOrBlank()
        val slug: String get() = "$owner/$repo"
        fun key(): String = slug.lowercase() + "@" + branch
    }

    // ------------------------------------------------------------- endpoints

    fun contentsUrl(account: Account, path: String) =
        "$API/repos/${account.owner}/${account.repo}/contents/$path"

    fun dispatchUrl(account: Account) =
        "$API/repos/${account.owner}/${account.repo}/actions/workflows/$TRAIN_WORKFLOW/dispatches"

    fun releaseByTagUrl(account: Account, tag: String = MODELS_TAG) =
        "$API/repos/${account.owner}/${account.repo}/releases/tags/$tag"

    fun headers(account: Account): Map<String, String> = buildMap {
        put("Accept", "application/vnd.github+json")
        put("X-GitHub-Api-Version", "2022-11-28")
        account.token?.takeIf { it.isNotBlank() }?.let { put("Authorization", "Bearer $it") }
    }

    // --------------------------------------------------------------- upload

    sealed class UploadResult {
        data class Uploaded(val path: String, val sha: String) : UploadResult()
        /** Identical content is already in the repository: no second upload. */
        data class AlreadyThere(val path: String) : UploadResult()
        data class Failed(val messageFa: String, val retryable: Boolean, val detail: String = "") : UploadResult()
    }

    fun exists(account: Account, path: String, retry: Retry = Retry()): Boolean {
        val response = retry.run { Http.request("GET", contentsUrl(account, path), headers(account)) }
        return response.code == 200
    }

    fun uploadDataset(
        account: Account,
        file: File,
        hash: String,
        appVersion: String,
        retry: Retry = Retry()
    ): UploadResult {
        if (!account.canWrite) {
            return UploadResult.Failed(
                "برای بارگذاری مجموعه، ابتدا در تنظیمات یک توکن دسترسی GitHub وارد کنید. " +
                    "توکن در برنامه ذخیره می‌شود و فقط برای همین مخزن استفاده می‌شود.",
                retryable = false
            )
        }
        val path = datasetPath(hash)
        if (exists(account, path, retry)) return UploadResult.AlreadyThere(path)

        val encoded = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        val body = Json.write(
            Json.obj(
                "message" to "dataset: $hash (app $appVersion, ${file.length()} bytes)",
                "content" to encoded,
                "branch" to account.branch,
                "committer" to Json.obj(
                    "name" to "FormOcr device",
                    "email" to "formocr-device@users.noreply.github.com"
                )
            )
        ).toByteArray(Charsets.UTF_8)

        val response = runCatching {
            retry.run {
                Http.request("PUT", contentsUrl(account, path), headers(account), body, "application/json")
            }
        }.getOrElse { t ->
            return UploadResult.Failed(
                "بارگذاری انجام نشد: ${t.message ?: t.javaClass.simpleName}",
                retryable = true,
                detail = t.javaClass.name
            )
        }
        return when {
            response.ok -> {
                val sha = runCatching { Json.parseObjectOrEmpty(response.body).obj("content").str("sha") }
                    .getOrNull().orEmpty()
                UploadResult.Uploaded(path, sha)
            }
            // 422 is what GitHub answers for "sha did not match" on a concurrent
            // upload — which means the file is there, from this or another device.
            response.code == 422 -> UploadResult.AlreadyThere(path)
            response.code == 401 || response.code == 403 -> UploadResult.Failed(
                "GitHub اجازهٔ نوشتن نداد (کد ${response.code}). توکن باید Contents: read/write " +
                    "و Actions: read/write روی همین مخزن داشته باشد. ${response.message() ?: ""}".trim(),
                retryable = false,
                detail = response.body.take(400)
            )
            response.code == 404 -> UploadResult.Failed(
                "مخزن ${account.slug} یا شاخهٔ ${account.branch} پیدا نشد (کد 404). " +
                    "نام مخزن و شاخه را در تنظیمات بررسی کنید.",
                retryable = false,
                detail = response.body.take(400)
            )
            else -> UploadResult.Failed(
                "بارگذاری با کد ${response.code} رد شد: ${response.message() ?: "بدون توضیح"}",
                retryable = retry.retryable(response),
                detail = response.body.take(400)
            )
        }
    }

    // -------------------------------------------------------------- trigger

    /** Starts the training workflow with the dataset this commit produced. */
    fun dispatchTraining(
        account: Account,
        datasetPath: String,
        hash: String,
        retry: Retry = Retry()
    ): UploadResult {
        val body = Json.write(
            Json.obj(
                "ref" to account.branch,
                "inputs" to Json.obj(
                    "dataset_path" to datasetPath,
                    "dataset_sha256" to hash
                )
            )
        ).toByteArray(Charsets.UTF_8)
        val response = runCatching {
            retry.run { Http.request("POST", dispatchUrl(account), headers(account), body, "application/json") }
        }.getOrElse { t ->
            return UploadResult.Failed(
                "شروع آموزش انجام نشد: ${t.message ?: t.javaClass.simpleName}", true, t.javaClass.name
            )
        }
        // 204 No Content is the documented success answer.
        return when {
            response.code == 204 || response.code == 201 || response.code == 200 ->
                UploadResult.Uploaded(datasetPath, hash)
            response.code == 404 -> UploadResult.Failed(
                "گردش‌کار ${GitHubApi.TRAIN_WORKFLOW} در مخزن ${account.slug} پیدا نشد (کد 404). " +
                    "فایل گردش‌کار باید روی شاخهٔ ${account.branch} باشد.",
                retryable = false,
                detail = response.body.take(400)
            )
            response.code == 401 || response.code == 403 -> UploadResult.Failed(
                "GitHub اجازهٔ اجرای گردش‌کار نداد (کد ${response.code}). " +
                    "توکن به مجوز Actions: read/write نیاز دارد.",
                retryable = false,
                detail = response.body.take(400)
            )
            else -> UploadResult.Failed(
                "شروع آموزش با کد ${response.code} رد شد: ${response.message() ?: "بدون توضیح"}",
                retryable = retry.retryable(response),
                detail = response.body.take(400)
            )
        }
    }

    // ---------------------------------------------------------- model index

    data class Asset(val name: String, val url: String, val size: Long)

    /** Assets of the `models-latest` release, or a Persian reason why not. */
    fun releaseAssets(account: Account, retry: Retry = Retry()): Result<List<Asset>> = runCatching {
        val response = retry.run { Http.request("GET", releaseByTagUrl(account), headers(account)) }
        when (response.code) {
            200 -> {
                val root = Json.parseObjectOrEmpty(response.body)
                root.list("assets").mapNotNull { item ->
                    val o = item as? Map<*, *> ?: return@mapNotNull null
                    val name = o.str("name") ?: return@mapNotNull null
                    val url = o.str("browser_download_url") ?: o.str("url") ?: return@mapNotNull null
                    Asset(name, url, o.long("size") ?: 0L)
                }
            }
            404 -> error(
                "هنوز هیچ نسخهٔ مدلی منتشر نشده است (برچسب $MODELS_TAG در ${account.slug} نیست)."
            )
            401, 403 -> error("دسترسی به مخزن ${account.slug} رد شد (کد ${response.code}).")
            else -> error("فهرست مدل‌ها با کد ${response.code} دریافت نشد: ${response.message() ?: ""}")
        }
    }
}
