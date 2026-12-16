"""Local diagnostic bridge: bundled ONNX and host Tesseract, not Android JNI."""
import base64,sys
import numpy as np,onnxruntime as ort,tesserocr
from PIL import Image
opts=ort.SessionOptions();opts.intra_op_num_threads=2
s=ort.InferenceSession('app/src/main/assets/models/digits_crnn.onnx',opts,providers=['CPUExecutionProvider'])
api=tesserocr.PyTessBaseAPI(path='app/src/main/assets/tessdata',lang='fas',psm=10)
api.SetVariable('tessedit_char_whitelist','۰۱۲۳۴۵۶۷۸۹')
for line in sys.stdin:
 kind,w,h,b=line.strip().split('|');raw=base64.b64decode(b)
 if kind=='C':
  x=np.frombuffer(raw,dtype='>f4').astype('float32').reshape(1,1,32,128)
  z=s.run(None,{'input':x})[0][0];v=z.argmax(-1);prev=-1;text='';cs=[]
  p=np.exp(z-z.max(-1,keepdims=True));p/=p.sum(-1,keepdims=True)
  for i,k in enumerate(v):
   if k!=prev and k:text+=str(k-1);cs.append(float(p[i,k]))
   prev=k
  print(text+'|'+str(float(np.mean(cs)) if cs else 0),flush=True)
 else:
  api.SetImage(Image.frombytes('L',(int(w),int(h)),raw));text=api.GetUTF8Text().strip();api.Clear()
  print(base64.b64encode(text.encode()).decode(),flush=True)
