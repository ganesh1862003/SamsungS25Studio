import csv,numpy as np,torch,hashlib,sys,collections
torch.manual_seed(0)
import os
R=os.path.join(os.path.dirname(os.path.abspath(__file__)),'..','auto-scene-score','')
T={r['id']:r for f in('manifest.csv','manifest-2.csv') for r in csv.DictReader(open(R+f))}
AU={r['id']:r['author'] for f in('credits.csv','sources-2.csv') for r in csv.DictReader(open(R+f))}
C="BIRD PET ANIMAL FOOD DRINK PERSON GROUP EVENT SPORT VEHICLE BUILDING INTERIOR CITYSCAPE STREET LANDSCAPE WATER SNOW SKY NIGHT_SKY FIREWORKS PLANT PRODUCT TEXT_DOCUMENT SCREEN GENERAL".split()
def Yof(ids):return np.array([[c in T[i]['exact'].split('|') for c in C] for i in ids],np.float32)
def fold(i):
    i=i.removesuffix('-dim');return int(hashlib.sha256((AU.get(i) or i).encode()).hexdigest(),16)%5
def fit(X,Y,reg=1e-3,steps=150,w=None):
    mu,sd=X.mean(0),X.std(0)+1e-6;Xt=torch.tensor((X-mu)/sd/np.sqrt(X.shape[1])*8,dtype=torch.float32);Yt=torch.tensor(Y/Y.sum(1,keepdims=True))
    cw=(Y/Y.sum(1,keepdims=True)/np.sqrt(Y.sum(0).clip(1))).sum(1);cw=torch.tensor(cw/cw.mean())
    if w is not None:cw=cw*torch.tensor(w,dtype=torch.float32)
    W=torch.zeros(X.shape[1],Y.shape[1],requires_grad=True);b=torch.zeros(Y.shape[1],requires_grad=True);o=torch.optim.Adam([W,b],.02)
    for _ in range(steps):
        l=-(torch.logsumexp(torch.log_softmax(Xt@W+b,1)+torch.log((Yt>0)+1e-9),1)*cw).mean()+reg*(W**2).sum();o.zero_grad();l.backward();o.step()
    return lambda Z:torch.softmax(torch.tensor((Z-mu)/sd/np.sqrt(X.shape[1])*8,dtype=torch.float32)@W+b,1).detach().numpy()
def rep(n,ids,P,t=.55):
    Y=Yof(ids)>0;b=P.argmax(1);m=P.max(1);ok=Y[np.arange(len(b)),b];d=np.array([i.endswith('-dim') for i in ids])
    for l,s in(('photo',~d),('dim',d)):print(f'{n:36s}{l:6s} best {100*ok[s].mean():.1f} | '+' '.join(f'>={q}: {100*(ok&(m>=q))[s].mean():.1f}/{100*(~ok&(m>=q))[s].mean():.1f}' for q in(.4,.5,.6,.7)))
if __name__=='__main__':
    ids=list(np.load('ids_learn.npy'));Y=Yof(ids);F=np.array([fold(i) for i in ids])
    for f in sys.argv[1:]:
        X=np.concatenate([np.load(g) for g in f.split('+')],1)
        for reg in(1e-4,3e-4):
            P=np.zeros_like(Y)
            for k in range(5):P[F==k]=fit(X[F!=k],Y[F!=k],reg)(X[F==k])
            rep(f+f' {reg}',ids,P)
