"""Offline page routing + existing Kotlin numeric parser and blank policy.
Not a production route: Paddle posterior is not calibrated to digit-model confidence.
"""
import csv
import json
import os
from pathlib import Path
import subprocess
import multipage_reader_probe as bridge
from probe_script_routing import script_route
ROOT=Path(__file__).resolve().parents[2]
OUT=ROOT/'.cache/routed-parser'


def main():
    OUT.mkdir(parents=True,exist_ok=True);bridge.OUT=OUT/'reader';bridge.compile_bridge()
    report=ROOT/'reports/preprocessing-parity/fresh'
    rows=list(csv.DictReader((report/'exact-paddle.csv').open()))
    decisions={p:script_route([(int(r['row']),r['kotlin_prep_raw'],float(r['kotlin_prep_confidence'])) for r in rows if r['page']==p]) for p in dict.fromkeys(r['page'] for r in rows)}
    inputs=[]
    for i,r in enumerate(rows):
        if r['group']=='fresh_latin':stem=ROOT/f".cache/fresh-page-verification/reader/{r['page']}_{r['row']}_{r['column']}_runtime"
        else:
            key=f"{r['page']}_{r['row']}_{r['column']}"+('_0_0' if r['page']=='scan85' else '')
            stem=ROOT/f'.cache/preprocessing-parity/reader/{key}_runtime'
        raw=r['kotlin_prep_raw'];assert '\t' not in raw and '\n' not in raw
        inputs.append(f"{i}\t{stem}.png\t{r['column']}\t{raw}\t{r['kotlin_prep_confidence']}\n")
    (OUT/'input.tsv').write_text(''.join(inputs))
    (bridge.OUT/'Main.kt').write_text('''package ir.atieh.formocr.pipeline
fun main(args:Array<String>) {
 java.io.File(args[1]).printWriter().use { out -> java.io.File(args[0]).forEachLine { line ->
  val p=line.split("\\t");val im=javax.imageio.ImageIO.read(java.io.File(p[1]));val gray=Gray.of(im.width,im.height)
  for(y in 0 until im.height) for(x in 0 until im.width) gray[x,y]=im.raster.getSample(x,y,0)
  val column=TableColumn.of(Column.fromKey(p[2])!!)
  val hasInk=CellPreparer.hasMeaningfulInk(gray,allowNumericZeroMarks=column.isNumeric)
  val v=if(hasInk) NumericCellParser.parse(p[3],p[4].toFloat(),column,1,true)
        else NumericCellParser.parse("",0f,column,1,false)
  out.println(listOf(p[0],v?.normalized ?: "<null>",v?.uncertain.toString(),v?.note ?: "",hasInk.toString()).joinToString("\\t"))
 } }
}
''')
    subprocess.run([os.environ['KOTLINC'],*[str(p) for p in bridge.OUT.glob('*.kt')],'-include-runtime','-d',str(bridge.OUT/'reader.jar')],check=True)
    subprocess.run([str(Path(os.environ['JAVA_HOME'])/'bin/java'),'-jar',str(bridge.OUT/'reader.jar'),str(OUT/'input.tsv'),str(OUT/'output.tsv')],check=True)
    parsed={}
    for line in (OUT/'output.tsv').read_text().splitlines():
        index,norm,uncertain,note,hasInk=line.split('\t');parsed[int(index)]=dict(parsed_numeric=norm,parser_uncertain=uncertain,parser_note=note,has_ink=hasInk)
    output=[]
    for i,r in enumerate(rows):
        candidate=parsed[i];text_route=decisions[r['page']]['route']=='text'
        selected_correct=candidate['parsed_numeric']==r['expected'] if text_route else r['digit_model_correct']=='True'
        output.append(r|candidate|dict(route=decisions[r['page']]['route'],selected_correct=selected_correct))
    summary={}
    for group in ['fresh_latin','previous_persian']:
        group_rows=[r for r in output if r['group']==group]
        summary[group]=dict(n=len(group_rows),baseline_correct=sum(r['digit_model_correct']=='True' for r in group_rows),routed_raw_correct=sum((r['kotlin_prep_correct']=='True') if r['route']=='text' else r['digit_model_correct']=='True' for r in group_rows),routed_parser_correct=sum(r['selected_correct'] for r in group_rows),regressed=sum(r['digit_model_correct']=='True' and not r['selected_correct'] for r in group_rows),text_routed_review_count=sum(r['route']=='text' and r['parser_uncertain']=='true' for r in group_rows),empty_to_zero=sum(r['route']=='text' and not r['kotlin_prep_raw'].strip() and r['parsed_numeric']=='0' for r in group_rows))
    with (report/'routed-parser.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(output[0]));writer.writeheader();writer.writerows(output)
    (report/'routed-parser.json').write_text(json.dumps(dict(summary=summary,decisions=decisions,limits='Experimental page selector on already-seen pages. Existing numeric blank/alias policies applied to Paddle outputs; empty low-confidence may become uncertain zero. No Android engine routing, tensor generation null handling, or confidence calibration validation.'),indent=2))
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
