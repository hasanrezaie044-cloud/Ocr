package ir.atieh.formocr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.FormOcrApp
import kotlinx.coroutines.launch

/**
 * Backup / restore.
 *
 * Both actions report what happened in one line under the buttons: a backup that
 * silently wrote nothing (no room, revoked Uri) and one that worked looked
 * identical before.
 */
@Composable
internal fun BackupButtons(app: FormOcrApp) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var message by remember { mutableStateOf <String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val backupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val dao = app.database.formDao()
                    val recs = dao.allRecords()
                    val map = recs.associate { it.id to dao.cells(it.id) }
                    // Training samples and confirmed geometries travel with the
                    // records: a restore that only replayed documents left the
                    // training screen empty, because the crops are files and the
                    // lattices live outside the database.
                    val samples = app.database.trainingDao().all()
                    val payload = ir.atieh.formocr.data.Backup.Training(
                        samples = samples.map { s ->
                            ir.atieh.formocr.data.Backup.Sample(
                                text = s.text,
                                category = s.category,
                                groupId = s.groupId,
                                verified = s.verified,
                                source = s.source,
                                note = s.note,
                                createdAt = s.createdAt,
                                contentHash = s.contentHash,
                                cropBase64 = s.imagePath?.let { p ->
                                    runCatching {
                                        java.io.File(app.filesDir, p).readBytes()
                                    }.getOrNull()?.let { bytes ->
                                        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                                    }
                                }
                            )
                        },
                        geometries = ir.atieh.formocr.data.TableGeometryStore.exportText(app.filesDir)
                    )
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        ir.atieh.formocr.data.Backup.write(recs, map, out, payload)
                    } ?: error("قابل نوشتن نبود")
                }
                }.onSuccess {
                    message = "پشتیبان نوشته شد و آمادهٔ نگهداری است"
                    failed = false
                    ir.atieh.formocr.pipeline.AppLog.add("پشتیبان: نوشته شد")
                }.onFailure { t ->
                    message = "پشتیبان نوشته نشد: ${t.message ?: t.javaClass.simpleName}"
                    failed = true
                    ir.atieh.formocr.pipeline.AppLog.add("پشتیبان: ناموفق", t)
                }
            }
        } else {
            message = "پشتیبان‌گیری لغو شد"
            failed = false
        }
    }
    val restoreLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val dao = app.database.formDao()
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        ir.atieh.formocr.data.Backup.restore(
                            input,
                            sink = { rec, cells -> dao.save(rec, cells) },
                            onTraining = { t ->
                                val tdao = app.database.trainingDao()
                                for (s in t.samples) {
                                    val path = s.cropBase64?.let { b64 ->
                                        runCatching {
                                            val bytes = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
                                            ir.atieh.formocr.pipeline.training.SampleStorage
                                                .saveBytes(app.filesDir, bytes, "restored-" + System.nanoTime())
                                        }.getOrNull()
                                    }
                                    tdao.insert(
                                        ir.atieh.formocr.data.TrainingSampleEntity(
                                            text = s.text,
                                            category = s.category,
                                            groupId = s.groupId,
                                            imagePath = path,
                                            verified = s.verified,
                                            createdAt = s.createdAt,
                                            contentHash = s.contentHash,
                                            note = s.note,
                                            source = s.source
                                        )
                                    )
                                }
                                ir.atieh.formocr.data.TableGeometryStore
                                    .importText(app.filesDir, t.geometries)
                            }
                        ) ?: error("فایل خوانده نشد")
                    }
                }
                }.onSuccess {
                    message = "بازگردانی انجام شد"
                    failed = false
                    ir.atieh.formocr.pipeline.AppLog.add("بازگردانی: انجام شد")
                }.onFailure { t ->
                    message = "بازگردانی ناموفق: ${t.message ?: t.javaClass.simpleName}"
                    failed = true
                    ir.atieh.formocr.pipeline.AppLog.add("بازگردانی: ناموفق", t)
                }
            }
        } else {
            message = "بازگردانی لغو شد"
            failed = false
        }
    }
    androidx.compose.foundation.layout.Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { backupLauncher.launch("formocr-backup.json") }
            ) { Text("تهیهٔ پشتیبان") }
            OutlinedButton(
                onClick = { restoreLauncher.launch(arrayOf("application/json", "*/*")) }
            ) { Text("بازگردانی") }
        }
        if (message != null) {
            androidx.compose.foundation.layout.Spacer(androidx.compose.foundation.layout.height(6.dp))
            Text(
                message!!,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = if (failed) androidx.compose.material3.MaterialTheme.colorScheme.error
                else androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
