from pathlib import Path
import numpy as np,onnxruntime as ort,json,hashlib
import argparse
ap=argparse.ArgumentParser(description="Development-only identical Kotlin-tensor comparison; not a full OCR benchmark")
ap.add_argument('--scan105-work',type=Path,required=True)
ap.add_argument('--scan111-work',type=Path,required=True)
ap.add_argument('--candidate',required=True)
ap.add_argument('--out',type=Path,required=True)
args=ap.parse_args()
opts=ort.SessionOptions();opts.intra_op_num_threads=2
models={'bundled':'app/src/main/assets/models/digits_crnn.onnx','candidate':args.candidate}
km=[80,160,80,160,80,80,160,160,60,160,160,160,80,80,160,80,160,80,160,100,160,80,160,80,160,80,160,160,160,80,80,160,80,60,160,60,80,80]
result={}
for page,root in [('105',args.scan105_work),('111',args.scan111_work)]:
 ten={2,4,7,8,10,11,12,15,17,19,21,23,25,27,28,29,32,35}|({31} if page=='111' else set())
 for model,path in models.items():
  s=ort.InferenceSession(path,opts,providers=['CPUExecutionProvider']);n=correct=rawcorrect=falsezero=0;bad=[]
  for row in range(1,39):
   for col in range(1,7):
    if col==4 and row in {2,3,6,16,26,30,37}:continue
    ref=str(km[row-1]) if col==6 else ('10' if row in ten else '0') if col==5 else '0'
    f=root/'tensors'/f'original-0-{row}-{col}.f32';hyp=''
    if f.exists():
     x=np.fromfile(f,dtype='>f4').astype('float32').reshape(1,1,32,128)
     pred=s.run(None,{s.get_inputs()[0].name:x})[0][0].argmax(-1);prev=-1
     for k in pred:
      if k!=prev and k: hyp+=str(k-1)
      prev=k
    zero=f.with_suffix('.zero').read_text()=='true';rawcorrect+=hyp==ref;hyp='0' if zero else hyp
    n+=1;correct+=hyp==ref;falsezero+=zero and ref!='0'
    if hyp!=ref:bad.append({'row':row,'col':col,'reference':ref,'output':hyp})
  result[f'{page}-{model}']={'n':n,'raw_correct':rawcorrect,'reviewable_zero_correct':correct,'false_zero':falsezero,'errors':bad,'sha256':hashlib.sha256(Path(path).read_bytes()).hexdigest()}
  print(page,model,n,rawcorrect,correct)
args.out.write_text(json.dumps(result,indent=2))
