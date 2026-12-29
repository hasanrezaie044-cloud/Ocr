from pathlib import Path
import json,os
rows=json.loads(Path('regression94-results.json').read_text());assert len(rows)==240
summary=dict(variant=os.environ['VARIANT'],cases=len(rows),phoneTested=False,architecture='Android x86_64 emulator',oldFormDifferences=[r for r in rows if r['form']=='old40'and r['value']!=r['phone93']])
for form in ['old40','new40']:
 for col in ['date','hours','km']:
  rr=[r for r in rows if r['form']==form and r['column']==col];rr.sort(key=lambda r:r['row'])
  data=dict(form=form,column=col,values=[r['value']for r in rr])
  print('::notice title=regression94-values::'+json.dumps(data,ensure_ascii=False).replace('%','%25').replace('\n','%0A'))
print('::notice title=regression94-summary::'+json.dumps(summary,ensure_ascii=False).replace('%','%25').replace('\n','%0A'))
Path('regression94-summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2))
