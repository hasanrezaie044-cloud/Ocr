"""Reconstruct exact approved experimental app without touching checkout's app."""
from pathlib import Path
import hashlib,json,os,subprocess
repo=Path.cwd();manifest=json.loads((repo/'delivery/date-audit-test/manifest.json').read_text())
patch=repo/'delivery/date-audit-test/source.patch'
assert hashlib.sha256(patch.read_bytes()).hexdigest()==manifest['patchSha256']
source=Path(os.environ['RUNNER_TEMP'])/'date-audit-build';source.mkdir()
p=subprocess.Popen(['git','archive',manifest['base']],stdout=subprocess.PIPE)
subprocess.run(['tar','-x','-C',str(source)],stdin=p.stdout,check=True);p.stdout.close();assert p.wait()==0
subprocess.run(['git','apply','--check',str(patch)],cwd=source,check=True)
subprocess.run(['git','apply',str(patch)],cwd=source,check=True)
actual={str(p.relative_to(source)):hashlib.sha256(p.read_bytes()).hexdigest()for p in (source/'app').rglob('*')if p.is_file()}
assert actual==manifest['sourceHashes'],'Source must match tested working app exactly'
# Restore only the referenced, already-committed helper in the isolated build.
# Do not undo the user's local deletion in the checkout.
for item in manifest.get('buildSupport',[]):
    data=(repo/item['source']).read_bytes()
    assert hashlib.sha256(data).hexdigest()==item['sha256']
    original=subprocess.check_output(['git','show',item['origin']+':'+item['path']])
    assert data==original
    target=source/item['path'];assert not target.exists();target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(data)
# Packaging-only isolation: no overwrite/downgrade of the user's installed production app.
pack=manifest['packaging'];p=source/'app/build.gradle.kts';s=p.read_text()
assert 'applicationId = "ir.atieh.formocr"'in s and 'versionCode = 85'in s
s=s.replace('applicationId = "ir.atieh.formocr"','applicationId = "'+pack['applicationId']+'"').replace('versionCode = 85','versionCode = '+str(pack['versionCode'])).replace('versionName = "1.20.19"','versionName = "'+pack['versionName']+'"');p.write_text(s)
p=source/'app/src/main/AndroidManifest.xml';s=p.read_text();assert 'android:label="@string/app_name"'in s;s=s.replace('android:label="@string/app_name"','android:label="'+pack['label']+'"');p.write_text(s)
Path('build-evidence').mkdir(exist_ok=True)
Path('build-evidence/source-identity.json').write_text(json.dumps(dict(base=manifest['base'],sourceFilesVerified=len(actual),patchSha256=manifest['patchSha256'],packaging=pack,buildSupport=manifest.get('buildSupport',[]),notDelivered93=True,deviceTested=False),indent=2))
with open(os.environ['GITHUB_ENV'],'a')as f:f.write('BUILD_SOURCE='+str(source)+'\n')
print('Verified exact app source; experimental package only:',pack)
