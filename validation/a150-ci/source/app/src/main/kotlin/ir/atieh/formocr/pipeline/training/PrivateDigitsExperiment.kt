package ir.atieh.formocr.pipeline.training

import java.io.File
import java.security.MessageDigest

/** Explicit opt-in for ONE evaluated private model, never an automatic promotion rule. */
object PrivateDigitsExperiment {
    // Retired: trained with left-aligned full-cell input, not CellPreparer.
    const val INPUT_CONTRACT_SUPPORTED = false
    const val ID = "digits-1797409307-private-digits-trial"
    const val MODEL_SHA = "fe7db5f8610306c31df29a279e09d786f53a63fc97a5bf57c8628dc2d0baaf95"
    const val CHARSET_SHA = "fa624b3fdeb672c181f65d9bc6fd0c2fba30595c5240064f53d767b8379afdf4"

    fun matches(card: ModelCard): Boolean = card.id == ID && card.category == ModelCategory.DIGITS

    fun verified(card: ModelCard, root: File): Boolean = INPUT_CONTRACT_SUPPORTED && matches(card) &&
        hash(root, card.file) == MODEL_SHA && hash(root, card.charsetFile) == CHARSET_SHA

    private fun hash(root: File, name: String?): String? = runCatching {
        if (name == null) return@runCatching null
        val file = File(root, name)
        if (file.canonicalFile.parentFile != root.canonicalFile || !file.isFile) return@runCatching null
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }.getOrNull()

    fun activate(state: RegistryState, id: String, root: File, confirmed: Boolean): RegistryState? {
        val card = state.models.firstOrNull { it.id == id } ?: return null
        if (!confirmed || card.status != ModelStatus.TRIAL || !verified(card, root)) return null
        return RegistryState(state.models.map {
            when {
                it.id == id -> it.copy(status = ModelStatus.PRODUCTION)
                it.category == ModelCategory.DIGITS && it.status == ModelStatus.PRODUCTION ->
                    it.copy(status = ModelStatus.ARCHIVED)
                else -> it
            }
        })
    }

    /** A bundled fallback has no registry card: demotion restores it as well. */
    fun stop(state: RegistryState): RegistryState? {
        val active = state.production(ModelCategory.DIGITS) ?: return null
        if (!matches(active)) return null
        val previous = state.models.filter {
            it.category == ModelCategory.DIGITS && it.status == ModelStatus.ARCHIVED
        }.maxByOrNull { it.trainedAt }
        return RegistryState(state.models.map {
            when (it.id) {
                active.id -> it.copy(status = ModelStatus.TRIAL)
                previous?.id -> it.copy(status = ModelStatus.PRODUCTION)
                else -> it
            }
        })
    }
}
