"""Fine-tune a small backbone on by-eye labels plus the teacher's soft labels for the pool."""
import sys,time,json,numpy as np,torch,timm,torch.nn.functional as TF
from head import C,Yof,rep
torch.set_num_threads(4)
import argparse
a=argparse.ArgumentParser();a.add_argument('--model',default='mobilenetv3_large_100.miil_in21k');a.add_argument('--size',type=int,default=224);a.add_argument('--epochs',type=int,default=8);a.add_argument('--bs',type=int,default=64);a.add_argument('--lr',type=float,default=1e-3)
a.add_argument('--out',default='student');a.add_argument('--dev',type=int,default=0);a.add_argument('--init');a.add_argument('--labrep',type=int,default=2);a=a.parse_args()
rng=np.random.default_rng(0);torch.manual_seed(0)
t3=np.load('teacher3.npz');nl=len(t3['ids_lab']);cache=np.load('c_all3.npy',mmap_mode='r')
Tp=t3['p_pool'];items=list(range(nl))*a.labrep+[nl+k for k in range(len(Tp)) if Tp[k].max()>=.35]
S=np.stack([t3['y_lab'][j] if j<nl else Tp[j-nl] for j in items]);w=(S/np.sqrt(S.sum(0,keepdims=True))).sum(1);w/=w.mean();w=np.clip(w,.4,3);w=np.where([j<nl for j in items],w*1.5,w).astype(np.float32)
print(len(items),'items',dict(zip(C,S.sum(0).round().astype(int))),flush=True)
m=timm.create_model(a.model,pretrained=True,num_classes=len(C),drop_rate=.2,drop_path_rate=.05)
if a.init:m.load_state_dict(torch.load(a.init))
cfg=timm.data.resolve_model_data_config(m);mean=torch.tensor(cfg['mean']).view(1,3,1,1);std=torch.tensor(cfg['std']).view(1,3,1,1)
m=m.to(memory_format=torch.channels_last)
def aug(x):  # x uint8 NHWC -> normalised NCHW, like frames from a phone: other framing, light, colour, noise, blur
    x=x.permute(0,3,1,2).float()/255;n=len(x);u=lambda lo,hi:torch.rand(n)*(hi-lo)+lo
    s=u(.6,1.0)**.5;r=u(-.12,.12).exp();sx=(s*r).clamp(max=1);sy=(s/r).clamp(max=1);tx=(torch.rand(n)*2-1)*(1-sx);ty=(torch.rand(n)*2-1)*(1-sy);f=torch.where(torch.rand(n)<.5,-1.,1.);th=u(-.12,.12)
    A=torch.stack([torch.stack([f*sx*th.cos(),-sy*th.sin(),tx],1),torch.stack([f*sx*th.sin(),sy*th.cos(),ty],1)],1)
    x=TF.grid_sample(x,TF.affine_grid(A,(n,3,a.size,a.size),align_corners=False),mode='bilinear',padding_mode='reflection',align_corners=False)
    dim=torch.rand(n)<.3;v=lambda t:t.view(-1,1,1,1)
    b=torch.where(dim,u(.45,.8),u(.8,1.2));wb=torch.exp(torch.randn(n,3,1,1)*torch.where(v(dim),.12,.05));x=x*v(b)*wb
    g=x.mean((2,3),keepdim=True);x=(x-g)*v(u(.8,1.2))+g;gr=x.mean(1,keepdim=True);x=(x-gr)*v(u(.7,1.25))+gr
    bl=torch.rand(n)<.25;y=TF.avg_pool2d(TF.pad(x,(1,1,1,1),mode='reflect'),3,1);x=torch.where(v(bl),y,x)
    x=x+torch.randn_like(x)*v(torch.where(dim,u(.01,.07),u(0,.015)))
    e=torch.rand(n)<.15
    for i in torch.nonzero(e)[:,0]:h=int(a.size*.3);q=torch.randint(0,a.size-h,(2,));x[i,:,q[0]:q[0]+h,q[1]:q[1]+h]=x[i].mean()
    return ((x.clamp(0,1)-mean)/std).to(memory_format=torch.channels_last)
from PIL import Image
from feat import load
def ev(net,ids):
    net.eval();o=[]
    with torch.inference_mode():
        for k in range(0,len(ids),64):
            x=torch.stack([load('lab/'+i.removesuffix('-dim')+'.jpg',a.size,np.array(cfg['mean'],np.float32),np.array(cfg['std'],np.float32),i.endswith('-dim')) for i in ids[k:k+64]]);o.append(net(x).softmax(1).numpy())
    return np.concatenate(o)
devids=[str(i) for i in t3['dev']]
head=[p for n,p in m.named_parameters() if 'classifier' in n];hid={id(p) for p in head};body=[p for p in m.parameters() if id(p) not in hid]
opt=torch.optim.AdamW([{'params':body,'lr':a.lr*.3},{'params':head,'lr':a.lr}],weight_decay=.03);base=[g['lr'] for g in opt.param_groups]
N=len(items)//a.bs;tot=N*a.epochs;ema=timm.utils.ModelEmaV2(m,decay=.998);st=0;t0=time.time()
ln=torch.nn.BatchNorm2d
for ep in range(a.epochs):
    m.train();P=rng.permutation(len(items));L=0
    for k in range(N):
        b=np.sort(P[k*a.bs:(k+1)*a.bs]);x=torch.from_numpy(np.stack([cache[items[j]] for j in b]));y=torch.from_numpy(S[b]);ww=torch.from_numpy(w[b])
        f=min(1,(st+1)/200)*(.5*(1+np.cos(np.pi*st/tot))*.98+.02)
        for g,l in zip(opt.param_groups,base):g['lr']=l*f
        lo=torch.log_softmax(m(aug(x)),1);loss=(-(y*lo).sum(1)*ww).mean();opt.zero_grad();loss.backward();torch.nn.utils.clip_grad_norm_(m.parameters(),2.);opt.step();ema.update(m);L+=loss.item();st+=1
        if st==20:print('s/step',(time.time()-t0)/20,'steps',tot,flush=True)
    if not a.dev:rep(f'ep{ep} loss {L/N:.3f} {time.time()-t0:.0f}s',devids,ev(ema.module,devids))
    else:print(ep,L/N,time.time()-t0)
    sys.stdout.flush();torch.save(ema.module.state_dict(),a.out+'.pt')
