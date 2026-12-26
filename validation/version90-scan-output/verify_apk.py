"""Verify Android's update identity against the user's original #432 APK. Fail closed."""
from pathlib import Path
import hashlib, json, os, re, shutil, subprocess, zipfile
TEMP=Path(os.environ['RUNNER_TEMP'])
WORK=TEMP/'fixed-v90-scan-output-work'
OUT=TEMP/'fixed-v90-scan-output-evidence'
REFERENCE=TEMP/'version85-original-apk'
PUBLISH=TEMP/'verified-update'
TOOLS=Path(os.environ['ANDROID_HOME'])/'build-tools/35.0.0'
def run(*cmd): return subprocess.check_output([str(x) for x in cmd],text=True,stderr=subprocess.STDOUT)
def sha(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def unique(root,pattern):
    files=list(root.rglob(pattern))
    assert len(files)==1, 'Expected exactly one APK in '+str(root)
    return files[0]
def inspect(p):
    certs=run(TOOLS/'apksigner','verify','--verbose','--print-certs',p)
    signers=sorted(re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$',certs,re.M))
    assert signers and len(signers)==1, 'Expected one identifiable verified signer'
    badging=run(TOOLS/'aapt2','dump','badging',p)
    identity=re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",badging)
    assert identity, 'No Android package identity'
    permissions=sorted(re.findall(r"uses-permission(?:-sdk-\d+)?: name='([^']+)'",run(TOOLS/'aapt2','dump','permissions',p)))
    with zipfile.ZipFile(p) as z:
        names=z.namelist()
        assert z.testzip() is None
        libs=[n for n in names if n.startswith('lib/') and n.endswith('.so')]
        assert libs and all(n.startswith('lib/arm64-v8a/') for n in libs), 'Unexpected ABI'
        # Engines and trained data must be byte-identical to installed baseline.
        engines={n:hashlib.sha256(z.read(n)).hexdigest() for n in names if n.startswith('assets/') and n.endswith(('.onnx','.traineddata'))}
        assert len(engines)>=3, 'Missing OCR assets'
    return {'package':identity[1],'versionCode':int(identity[2]),'versionName':identity[3], 'signer_sha256':signers,'permissions':permissions,'ocr_asset_sha256':engines,'sha256':sha(p),'bytes':p.stat().st_size,'debuggable':"application-debuggable" in badging}
old=inspect(unique(REFERENCE,'*.apk'))
new_path=unique(WORK/'app/build/outputs/apk/release','*.apk')
new=inspect(new_path)
with zipfile.ZipFile(new_path) as z:
    dex=[z.read(n) for n in z.namelist() if n.endswith('.dex')]
    scan_dewarp_code=all(any(marker.encode('utf-8') in data for data in dex) for marker in ['Scan camera: final preview ready before OCR','Scan final export: mode=','پیش‌نمایش فایل اسکن نهایی'])
checks={'scan_dewarp_runtime_code_present':scan_dewarp_code,'original_is_expected_version':old['package']=='ir.atieh.formocr' and old['versionCode']==89 and old['versionName']=='1.20.23',
        'same_application_id':new['package']==old['package'],
        'same_signing_certificate':new['signer_sha256']==old['signer_sha256'],
        'strictly_newer_version':new['versionCode']>old['versionCode'] and new['versionCode']==90 and new['versionName']=='1.20.24',
        'not_debuggable':not new['debuggable'],
        'permissions_unchanged':new['permissions']==old['permissions'],
        'ocr_assets_unchanged':new['ocr_asset_sha256']==old['ocr_asset_sha256']}
evidence={'reference_run':51963791976,'reference_artifact':17918825243,'old':old,'new':new,'checks':checks,'device_installation':'NOT PERFORMED; package/certificate/version checks only'}
(OUT/'upgrade-compatibility.json').write_text(json.dumps(evidence,indent=2)+'\n')
print('::notice title=Verified update compatibility::'+json.dumps(evidence,separators=(',',':')))
assert all(checks.values()), 'Unsafe update; no APK will be published: '+str(checks)
summary=json.loads((OUT/'summary.json').read_text())
assert not summary['source_errors'] and all(s['exit_code']==0 for s in summary['stages'].values())
assert summary['totals']['failures']==0 and summary['totals']['errors']==0
PUBLISH.mkdir(exist_ok=False)
shutil.copyfile(new_path,PUBLISH/'formocr-1.20.24-90-update.apk')
shutil.copyfile(OUT/'upgrade-compatibility.json',PUBLISH/'upgrade-compatibility.json')
print('Update APK copied only after all gates passed.')
