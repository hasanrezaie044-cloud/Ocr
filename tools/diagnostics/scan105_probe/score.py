import argparse
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--work',type=Path,required=True);p.add_argument('--out',type=Path,required=True);args=p.parse_args()
import json,numpy as np,onnxruntime as ort
opts=ort.SessionOptions();opts.intra_op_num_threads=2
s=ort.InferenceSession('app/src/main/assets/models/digits_crnn.onnx',opts,providers=['CPUExecutionProvider'])
km=[80,160,80,160,80,80,160,160,60,160,160,160,80,80,160,80,160,80,160,100,160,80,160,80,160,80,160,160,160,80,80,160,80,60,160,60,80,80]
ten={2,4,7,8,10,11,12,15,17,19,21,23,25,27,28,29,32,35}
nonzero_highway={2,3,6,16,26,30,37}
results={};preds={}
for mode in ['binary-0','original-0','binary-2','original-2']:
 correct=total=0;per={};pr={}
 for row in range(1,39):
  for col in range(7):
   ref='0' if col in (1,2,3) or col==4 and row not in nonzero_highway else str(km[row-1]) if col==6 else ('10' if row in ten else '0') if col==5 else None
   f=(args.work / 'tensors' / f'{mode}-{row}-{col}.f32');hyp='';conf=0
   if f.exists():
    x=np.fromfile(f,dtype='>f4').astype('float32').reshape(1,1,32,128)
    z=s.run(None,{'input':x})[0][0];v=z.argmax(-1);prev=-1;cs=[]
    p=np.exp(z-z.max(-1,keepdims=True));p/=p.sum(-1,keepdims=True)
    for i,k in enumerate(v):
     if k!=prev and k!=0:hyp+=str(k-1);cs.append(float(p[i,k]))
     prev=k
    conf=float(np.mean(cs)) if cs else 0
   pr[f'{row}:{col}']={'hyp':hyp,'conf':conf,'ref':ref}
   if ref is not None:
    total+=1;correct+=hyp==ref
    q=per.setdefault(str(col),[0,0]);q[0]+=hyp==ref;q[1]+=1
 zero_correct=zero_false=0
 for key, prediction in pr.items():
  row,col=key.split(':')
  zero=(args.work / 'tensors' / f'{mode}-{row}-{col}.zero').read_text()=='true'
  prediction['isolated_zero']=zero
  if prediction['ref'] is not None:
   zero_correct+=('0' if zero else prediction['hyp'])==prediction['ref']
   zero_false+=zero and prediction['ref']!='0'
 results[mode]={'correct':correct,'total':total,'per':per,'with_reviewed_zero':zero_correct,'false_zero_on_labelled':zero_false}
 preds[mode]=pr
 print(mode,correct,total,per)
 print('firstrow',[pr[f'1:{c}']['hyp'] for c in range(7)])
(args.out / 'runtime-prep-results.json').write_text(json.dumps({'results':results,'predictions':preds},indent=2))
