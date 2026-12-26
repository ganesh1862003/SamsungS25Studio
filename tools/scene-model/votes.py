"""votes.py <onnx> <out.csv>: the model's shares for every test photo, prepared exactly as the app does (box average)."""
import sys,csv,json,numpy as np,onnxruntime as o,os
from PIL import Image
from head import C
from dimm import dim
so=o.SessionOptions();so.intra_op_num_threads=2;s=o.InferenceSession(sys.argv[1],so,providers=['CPUExecutionProvider']);S=int(sys.argv[3]) if len(sys.argv)>3 else 224
import os
R=os.path.join(os.path.dirname(os.path.abspath(__file__)),'..','auto-scene-score','')
def box(a,n=S):
    h,w=a.shape[:2];I=np.zeros((h+1,w+1,3),np.int64);I[1:,1:]=a.astype(np.int64).cumsum(0).cumsum(1)
    y0=np.arange(n)*h//n;y1=np.maximum(y0+1,(np.arange(n)+1)*h//n);x0=np.arange(n)*w//n;x1=np.maximum(x0+1,(np.arange(n)+1)*w//n)
    t=I[y1][:,x1]-I[y0][:,x1]-I[y1][:,x0]+I[y0][:,x0];return (t/((y1-y0)[:,None]*(x1-x0)[None])[...,None]/255).astype(np.float32).transpose(2,0,1)
with open(sys.argv[2],'w') as f:
    f.write('id,'+','.join(C)+'\n')
    for r in csv.DictReader(open(R+'manifest-2.csv')):
        i=r['id']
        if r['set'].startswith('learn'):continue
        b=i.removesuffix('-dim');im=Image.open(f'lab/{b}.jpg').convert('RGB')
        if i.endswith('-dim'):im=dim(im,int(b.lstrip('p'),16)%2**32)
        p=s.run(None,{'image':box(np.asarray(im))[None]})[0][0];f.write(i+','+','.join(f'{v:.4f}' for v in p)+'\n')
