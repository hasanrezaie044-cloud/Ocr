"""Fixed tall-component counterfactual, offline only, not production stripping."""
import csv,json,argparse
from pathlib import Path
import cv2,numpy as np,onnxruntime as ort
from PIL import Image,ImageDraw
from audit_persian_ctc import log_probs,greedy_spans
ROOT=Path(__file__).resolve().parents[2]


def tall_mask(a,b):
    if a.shape!=(32,128) or b.shape!=a.shape or not np.isfinite(a).all() or not np.isfinite(b).all():
        raise ValueError('finite 32x128 tensors required')
    mask=np.zeros(a.shape,bool)
    # Fixed before inference: near-side, narrow, near-full-height components.
    # These are only morphology hypotheses, not guaranteed table-rule labels.
    for x in (a,b):
        n,labels,stats,_=cv2.connectedComponentsWithStats((x>=.2).astype(np.uint8),8)
        for i,(left,top,width,height,area) in enumerate(stats[1:],1):
            if height>=24 and width<=8 and (left+width<=48 or left>=80):
                mask|=labels==i
    return mask


def intervene(a,b,mask,mode):
    x=b.copy()
    if mode=='erase_candidate':x[mask]=0
    elif mode=='baseline_inside':x[mask]=a[mask]
    elif mode=='baseline_outside':x[~mask]=a[~mask]
    elif mode=='erase_baseline':
        x=a.copy();x[mask]=0
    else:raise ValueError(mode)
    return x


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--stress',action='store_true');args=parser.parse_args()
    source='kotlin-stress' if args.stress else 'kotlin'
    cache='kotlin-weighted-stress' if args.stress else 'kotlin-weighted'
    rows=list(csv.DictReader((ROOT/f'reports/persian-components/{source}/results.csv').open()))
    idx={(r['page'],r['row'],r['column'],r['dx'],r['dy'],r['variant']):r for r in rows}
    session=ort.InferenceSession(str(ROOT/'app/src/main/assets/models/digits_crnn.onnx'),providers=['CPUExecutionProvider'])
    records=[]
    for base in [r for r in rows if r['variant']=='runtime']:
        key=(base['page'],base['row'],base['column'],base['dx'],base['dy']);stem='_'.join(key[:3])+('' if key[0] in ('trace','reference') else '_'+key[3]+'_'+key[4])
        def load(v):return np.frombuffer((ROOT/f'.cache/{cache}/reader/{stem}_{v}.f32').read_bytes(),dtype='>f4').astype(np.float32).reshape(32,128)
        a=load('runtime')
        for variant in ('box_cv_compatible','gaussian_cv_compatible'):
            candidate=idx[*key,variant];b=load(variant);mask=tall_mask(a,b)
            for mode in ('erase_candidate','erase_baseline','baseline_inside','baseline_outside'):
                x=intervene(a,b,mask,mode)
                logits=session.run(None,{session.get_inputs()[0].name:x[None,None]})[0][0]
                raw=''.join(s['label'] for s in greedy_spans(log_probs(logits)) if s['label']!='blank')
                host=base if mode in ('erase_baseline','baseline_outside') else candidate
                host_raw=host['raw'].translate(str.maketrans('۰۱۲۳۴۵۶۷۸۹','0123456789'))
                if not mask.any():assert raw==host_raw
                if not args.stress and variant=='box_cv_compatible' and key[:3] in (('A','24','serial'),('A','25','serial'),('A','28','serial')) and mode=='erase_candidate':
                    evidence=ROOT/'reports/persian-components/rule-components';evidence.mkdir(exist_ok=True)
                    canvas=Image.new('RGB',(1048,470),'white');draw=ImageDraw.Draw(canvas)
                    for j,(label,tensor) in enumerate([('Candidate; red marks selected mask',b),('Erased candidate; no renormalization',x)]):
                        rgb=np.repeat(((1-np.clip(tensor,0,1))*255).astype(np.uint8)[:,:,None],3,axis=2)
                        if j==0:rgb[mask]=[255,0,0]
                        canvas.paste(Image.fromarray(rgb).resize((1024,192),Image.Resampling.NEAREST),(12,35+j*220))
                        draw.text((12,12+j*220),f'{stem}: {label}; raw {host_raw} -> {raw}; expected {base["expected"]}',fill='black')
                    canvas.save(evidence/f'{stem}_mask.png')
                records.append(dict(page=key[0],row=key[1],column=key[2],variant=variant,mode=mode,
                    dx=base['dx'],dy=base['dy'],expected=base['expected'],raw=raw,host_raw=host_raw,mask_pixels=int(mask.sum()),
                    raw_exact=raw==base['expected'],host_exact=host_raw==base['expected'],
                    old_regression=base['correct']=='True' and candidate['correct']=='False'))
    out=ROOT/('reports/persian-components/rule-components-stress' if args.stress else 'reports/persian-components/rule-components');out.mkdir(exist_ok=True)
    with (out/'results.csv').open('w') as f:
        w=csv.DictWriter(f,fieldnames=list(records[0]));w.writeheader();w.writerows(records)
    summary={}
    for v in ('box_cv_compatible','gaussian_cv_compatible'):
        summary[v]={}
        for mode in ('erase_candidate','erase_baseline','baseline_inside','baseline_outside'):
            g=[r for r in records if r['variant']==v and r['mode']==mode]
            summary[v][mode]=dict(n=len(g),affected=sum(r['mask_pixels']>0 for r in g),raw_exact=sum(r['raw_exact'] for r in g),
                improved=sum(r['raw_exact'] and not r['host_exact'] for r in g),regressed=sum(not r['raw_exact'] and r['host_exact'] for r in g))
    if args.stress:
        for v in summary:
            for mode in summary[v]:
                g=[r for r in records if r['variant']==v and r['mode']==mode and r['page'] not in ('trace','reference')]
                cells={}
                for r in g:cells.setdefault((r['page'],r['row'],r['column']),[]).append(r)
                assert len(cells)==307 and all(len(rs)==5 for rs in cells.values())
                summary[v][mode]['raw_correct_all_five_of_307']=sum(all(r['raw_exact'] for r in rs) for rs in cells.values())
    (out/'summary.json').write_text(json.dumps(dict(summary=summary,scope='Seen Persian cells. Fixed .2/height24/width8/side48,80 union component mask; no dilation, no renormalization, raw only; no production policy.'),indent=2))
    print(json.dumps(summary,indent=2))
    for r in records:
        if not args.stress and r['old_regression']:print(r['page'],r['row'],r['variant'],r['mode'],r['mask_pixels'],r['raw'])
if __name__=='__main__':main()
