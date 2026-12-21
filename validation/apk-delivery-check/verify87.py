"""Confirm the delivered minified APK contains the new reachable grid code, not only new version metadata."""
from pathlib import Path
import hashlib,json,os,zipfile
root=Path(os.environ['RUNNER_TEMP'])
def apk(folder):
    files=list((root/folder).rglob('*.apk')); assert len(files)==1;return files[0]
def dex(p):
    with zipfile.ZipFile(p) as z:
        return {n:z.read(n) for n in z.namelist() if n.endswith('.dex')}
old=apk('previous');new=apk('current');a=dex(old);b=dex(new)
markers=['سرستون‌های چاپی مستقل تأیید شد: ', 'جدول: مرزهای نزدیک فقط با شاهد خط چاپی واحد بازسنجی شدند؛ ']
checks={s:any(s.encode('utf-8') in data for data in b.values()) for s in markers}
result={'previous_apk_sha256':hashlib.sha256(old.read_bytes()).hexdigest(),'new_apk_sha256':hashlib.sha256(new.read_bytes()).hexdigest(),'dex_changed':{n:hashlib.sha256(v).hexdigest() for n,v in a.items()}!={n:hashlib.sha256(v).hexdigest() for n,v in b.items()},'new_runtime_markers':checks,'scope':'Static delivery verification only, not execution on device'}
(root/'bytecode-delivery.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
print('::notice title=Version87 runtime delivery proof::'+json.dumps(result,ensure_ascii=False,separators=(',',':')))
assert result['dex_changed'] and all(checks.values()), 'New runtime code is missing; do not deliver APK'
