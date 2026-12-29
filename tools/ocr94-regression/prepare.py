"""Reconstruct delivered93, optionally94; never modifies the checkout's dirty app tree."""
from pathlib import Path
import os,subprocess,shutil,json,hashlib
repo=Path.cwd();source=Path(os.environ['RUNNER_TEMP'])/('ocr94-'+os.environ['VARIANT']);source.mkdir()
archive=subprocess.Popen(['git','archive','d0b10ec0ef6ad41d42b90cd4937674c61a829b6a'],stdout=subprocess.PIPE)
subprocess.run(['tar','-x','-C',str(source)],stdin=archive.stdout,check=True);archive.stdout.close();assert archive.wait()==0
for name in ['app/src/main/kotlin/ir/atieh/formocr/ui/SettingsV5.kt','app/src/main/kotlin/ir/atieh/formocr/export/DiagnosticReportPdf.kt','app/src/main/kotlin/ir/atieh/formocr/export/DiagnosticReportPagination.kt','app/src/test/kotlin/ir/atieh/formocr/export/DiagnosticReportPaginationTest.kt']:
 target=source/name;target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes((repo/name).read_bytes())
for version,filename in [(20,'fixes'),(21,'diagnostics'),(22,'fixes'),(23,'diagnostics'),(24,'fixes'),(25,'fixes'),(26,'fixes'),(27,'fixes')]+([(28,'fixes')]if os.environ['VARIANT']=='candidate'else[]):
 patch=repo/f'delivery/ocr-1.20.{version}/{filename}.patch'
 subprocess.run(['git','apply','--check',str(patch)],cwd=source,check=True)
 subprocess.run(['git','apply',str(patch)],cwd=source,check=True)
 if version in (27,28):
  manifest=json.loads((repo/f'delivery/ocr-1.20.{version}/manifest.json').read_text())
  for entry in manifest['files']:assert hashlib.sha256((source/entry['path']).read_bytes()).hexdigest()==entry.get('afterSha256',entry.get('after')),entry['path']
assets=source/'app/src/androidTest/assets';assets.mkdir(parents=True,exist_ok=True)
shutil.copytree(repo/'tools/ocr94-regression/assets',assets,dirs_exist_ok=True)
tests=source/'app/src/androidTest/kotlin/ir/atieh/formocr/pipeline';tests.mkdir(parents=True,exist_ok=True)
shutil.copy2(repo/'tools/ocr94-regression/kotlin/Form94RegressionTest.kt',tests/'Form94RegressionTest.kt')
p=source/'app/build.gradle.kts';s=p.read_text();assert 'abiFilters += listOf("arm64-v8a")'in s;s=s.replace('abiFilters += listOf("arm64-v8a")','abiFilters += listOf("arm64-v8a", "x86_64")');p.write_text(s)
with open(os.environ['GITHUB_ENV'],'a')as f:f.write('BUILD_SOURCE='+str(source)+'\n')
print('Isolated',os.environ['VARIANT'],source,'TEST ONLY x86_64 added; no release output')
