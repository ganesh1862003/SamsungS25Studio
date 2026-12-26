import sys,torch,timm,numpy as np,csv,os,time
from PIL import Image
from concurrent.futures import ThreadPoolExecutor
sys.path.insert(0,'.')
MEAN={}
def load(p,s,mean,std,dim=False):
    im=Image.open(p).convert('RGB')
    if dim:
        from dimm import dim as d;im=d(im,int(os.path.basename(p)[:-4].lstrip('p'),16)%2**32)
    a=np.asarray(im.resize((s,s),Image.BILINEAR),np.float32)/255
    return torch.from_numpy(((a-mean)/std).transpose(2,0,1).astype(np.float32))
def feats(name,items,bs=32):
    m=timm.create_model(name,pretrained=True,num_classes=0).eval()
    c=timm.data.resolve_model_data_config(m);s=c['input_size'][-1];mean,std=np.array(c['mean'],np.float32),np.array(c['std'],np.float32)
    out=[];t=time.time()
    with ThreadPoolExecutor(4) as ex,torch.inference_mode():
        for k in range(0,len(items),bs):
            x=torch.stack(list(ex.map(lambda q:load(q[0],s,mean,std,q[1]),items[k:k+bs])));out.append(m(x).float().numpy())
    print(name,s,sum(p.numel() for p in m.parameters())/1e6,'M',round(time.time()-t),'s',flush=True)
    return np.concatenate(out)
