"""Fail-closed static route guards; not a substitute for device execution."""
from pathlib import Path
import json
ROOT=Path(__file__).resolve().parent/'source/app/src/main/kotlin/ir/atieh/formocr'
state=(ROOT/'ui/AppState.kt').read_text()
scanner=state.split('    fun processScannerUris(',1)[1].split('    private fun buildNotes(',1)[0]
assert 'recognizeAndStore(' not in scanner, 'Camera must stop at final preview before OCR'
assert 'renderPending(run)' in scanner and 'onNeedsReview(gray.captureRequiresReview)' in scanner
assert 'ScanPresentation.render(scan.rectified, mode)' in state
export=state.split('    suspend fun exportPageImage(',1)[1].split('    fun deleteRecord(',1)[0]
assert export.count('ScanImageExport.create(')==2, 'Both SAF and share must encode final derivative'
assert 'source.inputStream()' not in export and 'src.copyTo(' not in export
assert 'derivative.inputStream()' in export and 'withContext(Dispatchers.Main)' in export
assert 'ImageLoader.saveJpeg(appCtx, outcome.page' in state, 'Never overwrite original OCR frame'
nav=(ROOT/'ui/FormOcrNavHost.kt').read_text()
assert 'onNeedsReview = { needsCrop ->' in nav and 'if (needsCrop) nav.navigate(Routes.CROP)' in nav
assert 'ScanOutputPreview(record?.imagePath, mode)' in (ROOT/'ui/ReviewScreen.kt').read_text()
assert 'ScanImageExport.create(context,source,mode)' in (ROOT/'ui/ScanOutputPreview.kt').read_text()
assert 'ScanOutput.export(' in (ROOT/'pipeline/ScanImageExport.kt').read_text()
print(json.dumps({'static_wiring_guards':'passed','device_execution':False}))
