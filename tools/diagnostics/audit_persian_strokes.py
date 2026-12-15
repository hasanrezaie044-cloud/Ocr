"""Visual evidence and fixed-level ink topology, not segmentation for OCR."""
import csv
import json
from pathlib import Path
import cv2
import numpy as np
from PIL import Image, ImageDraw

ROOT=Path(__file__).resolve().parents[2]
LEVELS=(.2,.5,.8)


def topology(x,level,start=0,end=128):
    if x.shape!=(32,128) or not np.isfinite(x).all() or not 0<level<=1:
        raise ValueError('finite 32x128 tensor and fixed positive level required')
    mask=(x[:,start:end]>=level).astype(np.uint8)
    n,_,stats,centroids=cv2.connectedComponentsWithStats(mask,8)
    parts=[dict(area=int(s[4]),bbox=[int(s[0])+start,int(s[1]),int(s[0]+s[2])+start,int(s[1]+s[3])]) for s in stats[1:]]
    return dict(level=level,start=start,end=end,pixels=int(mask.sum()),components=n-1,parts=parts)


def main():
    regressions=list(csv.DictReader((ROOT/'reports/persian-components/regression-audit/disagreements.csv').open()))
    regressions=[r for r in regressions if r['status']=='regression']
    out=ROOT/'reports/persian-components/stroke-audit';out.mkdir(exist_ok=True)
    records=[]
    for r in regressions:
        key=f"{r['page']}_{r['row']}_{r['column']}"+('' if r['page']=='trace' else '_0_0')
        def load(v):
            return np.frombuffer((ROOT/f'.cache/kotlin-weighted/reader/{key}_{v}.f32').read_bytes(),dtype='>f4').astype(np.float32).reshape(32,128)
        a=load('runtime');b=load(r['variant'])
        start,end=(64,96) if r['page']=='trace' else (32,96) if (r['page'],r['row'])==('D','15') else (32,64)
        record={k:r[k] for k in ('page','row','column','variant','expected','baseline','candidate')}
        record['band']=[start,end]
        record['levels']={v:[topology(x,t) for t in LEVELS] for v,x in [('runtime',a),('candidate',b)]}
        record['band_levels']={v:[topology(x,t,start,end) for t in LEVELS] for v,x in [('runtime',a),('candidate',b)]}
        # Full tensor thresholds and band thresholds are separate; cutting a band can split strokes.
        records.append(record)
        raw_base=r['baseline_raw'].translate(str.maketrans('۰۱۲۳۴۵۶۷۸۹','0123456789'))
        raw_candidate=r['candidate_raw'].translate(str.maketrans('۰۱۲۳۴۵۶۷۸۹','0123456789'))
        canvas=Image.new('RGB',(1050,740),'#f7f7f7');d=ImageDraw.Draw(canvas)
        d.text((12,8),f"{key} / {r['variant']}  expected={r['expected']}  raw {raw_base} -> {raw_candidate}".encode('ascii','replace').decode(),fill='black')
        crop=Image.open(ROOT/f'.cache/kotlin-weighted/reader/{key}_runtime.png').convert('RGB')
        crop.thumbnail((1000,135));canvas.paste(crop.resize((crop.width*min(2,1000//crop.width),crop.height*min(2,1000//crop.width))), (12,35))
        panels=[('Runtime tensor',a),('Candidate tensor',b),('Signed difference: RED increase, BLUE decrease',None)]
        for i,(label,x) in enumerate(panels):
            y=170+i*150;d.text((12,y),label,fill='black')
            if x is not None:
                rgb=np.repeat(((1-np.clip(x,0,1))*255).astype(np.uint8)[:,:,None],3,axis=2)
            else:
                delta=b-a;rgb=np.full((32,128,3),255,np.uint8)
                rgb[:,:,1]=(255*(1-np.abs(delta))).astype(np.uint8)
                rgb[:,:,0]=(255*(1-np.maximum(-delta,0))).astype(np.uint8)
                rgb[:,:,2]=(255*(1-np.maximum(delta,0))).astype(np.uint8)
            image=Image.fromarray(rgb).resize((1024,128),Image.Resampling.NEAREST)
            canvas.paste(image,(12,y+17));d.rectangle((12+start*8,y+17,12+end*8-1,y+144),outline='#00a000',width=2)
        d.text((12,632),'Green rectangle: fixed sensitive band, NOT a proposed crop. Pixels enlarged 8x nearest-neighbor.',fill='black')
        d.text((12,653),'Difference uses original [0,1] scale; no contrast boosting. Threshold metrics are separate evidence.',fill='black')
        d.text((12,674),'Synthetic tensor coordinates do not directly identify a CTC frame or original-image stroke.',fill='black')
        canvas.save(out/f"{key}_{r['variant']}.png")
    (out/'topology.json').write_text(json.dumps(records,indent=2))
    print('wrote',len(records),'annotated cases and fixed-threshold metrics')


if __name__=='__main__':main()
