"""Surface actual Gradle failures and require passing real JUnit suite, including new tests."""
from pathlib import Path
import json,os,re,sys,xml.etree.ElementTree as ET
source=Path(os.environ['BUILD_SOURCE']);folder=source/'app/build/test-results/testReleaseUnitTest'
counts={k:0 for k in ['tests','failures','errors','skipped']}
files=list(folder.glob('*.xml'))
for p in files:
 suite=ET.parse(p).getroot()
 for k in counts:counts[k]+=int(suite.get(k,0))
 for fail in suite.iter('failure'):
  text=p.name+': '+fail.get('message','')+' '+(fail.text or '')[:3000]
  print('::error title=JUnit failure::'+text[:4000].replace('%','%25').replace('\n','%0A').replace('\r','%0D'))
Path('build-evidence/tests.json').write_text(json.dumps(counts,indent=2))
print('::notice title=Real Gradle JUnit results::'+json.dumps(counts))
log=Path('build-evidence/gradle.log')
if os.environ.get('GRADLE_STATUS')!='0':
 lines=log.read_text().splitlines();chosen=[l for l in lines if re.search(r'(^e: |FAILED|^FAILURE:|^\* What went wrong|^> |[Ee]xception|[Uu]nresolved reference)',l)]
 print('::error title=Build diagnostics::'+'\n'.join(chosen[-40:]or lines[-50:])[-9000:].replace('%','%25').replace('\n','%0A').replace('\r','%0D'))
 sys.exit(1)
assert files and counts['tests']>=90 and counts['failures']==counts['errors']==counts['skipped']==0,counts
for name,n in [('PrintedDateAuditTest',13),('DateFallbackRegressionTest',7)]:
 s=ET.parse(folder/f'TEST-ir.atieh.formocr.pipeline.{name}.xml').getroot()
 assert int(s.get('tests',0))==n and all(int(s.get(k,0))==0 for k in ['failures','errors','skipped']),name
