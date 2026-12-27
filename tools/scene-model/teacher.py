"""Teachers taught by every photo labelled by eye except the dev third of the fresh ones; answers for both pools."""
from head import *
import json
ld=lambda f:[str(i) for i in np.load(f)]
L=ld('ids_learn.npy');D=ld('ids_dev.npy');R_=ld('ids_fresh.npy');P1=ld('ids_pool.npy');P2=ld('ids_pool2.npy')
isdev=lambda i:int(hashlib.sha256(i.removesuffix('-dim').encode()).hexdigest(),16)%3==0
fr=np.array([isdev(i) for i in R_]);ids=np.array(L+D+list(np.array(R_)[~fr]));dv=list(np.array(R_)[fr]);Y=Yof(ids);F=np.array([fold(i) for i in ids])
def first(ids):
    o=np.zeros((len(ids),len(C)),np.float32)
    for k,i in enumerate(ids):o[k,C.index(T[i]['exact'].split('|')[0])]=1
    return o
YW=Y*.35+first(ids)
ns=sys.argv[1:];LV=0;LC=0;LP=0
for n in ns:
    r=np.load(f'r_{n}.npy');X=np.concatenate([np.load(f'f_{n}.npy'),np.load(f'd_{n}.npy'),r[~fr]])
    f=fit(X,Y,3e-4);pv=f(r[fr]);rep('dev '+n[:20],dv,pv);LV=LV+np.log(pv+1e-6)
    LP=LP+np.log(f(np.concatenate([np.load(f'p_{n}.npy'),np.load(f'q_{n}.npy')]))+1e-6)
    p=np.zeros_like(Y)
    for k in range(5):p[F==k]=fit(X[F!=k],Y[F!=k],3e-4)(X[F==k])
    LC=LC+np.log(p+1e-6)
g=lambda l:(lambda q:q/q.sum(1,keepdims=True))(np.exp(l/len(ns)))
pv=g(LV);rep('dev ensemble',dv,pv);pc=g(LC);rep('cv',list(ids),pc);pp=g(LP)
def per(ids,p):
    y=[T[i]['exact'].split('|') for i in ids];b=[C[k] for k in p.argmax(1)]
    for c in('SKY','EVENT','PRODUCT','DRINK','SNOW','GENERAL','PERSON','GROUP'):
        s=[k for k in range(len(ids)) if y[k][0]==c] or [0];print(c,len(s),'ok',round(100*np.mean([b[k] in y[k] for k in s])),collections.Counter(b[k] for k in s).most_common(5))
per(dv,pv)
# what people said is in the second pool's photos tips the balance
J=json.load(open('pool2.json'));q=pp[len(P1):]
boost=np.ones_like(q);B=dict(EVENT=2.5,SKY=2,PRODUCT=2.5,SNOW=2)
strong=set('Party,Birthday,Nightclub,Disco,Disc jockey,Wedding reception,Confetti,Costume party,Karaoke,Prom,Rave,Music venue,Rock concert,Concert,Dance,Sunset,Sunrise,Rainbow,Cumulus,Afterglow,Red sky at morning,Lightning,Dusk,Dawn'.split(','))
for k,i in enumerate(P2):
    c,x=J[i][0],J[i][-1];boost[k,C.index(c)]=B[c]*(2 if x in strong else 1)
    if c=='PRODUCT':boost[k,C.index('GENERAL')]=.4
q=q*boost;q/=q.sum(1,keepdims=True);h=[J[i][0] for i in P2]
for c in B:print(c,collections.Counter(C[k] for k,x in zip(q.argmax(1),h) if x==c).most_common(8))
pp=np.concatenate([pp[:len(P1)],q]).astype(np.float32)
keep=np.array([not i.endswith('-dim') for i in ids])
yw=YW/YW.sum(1,keepdims=True);t=pc*Y;t=np.where(t.sum(1,keepdims=True)>1e-3,t/t.sum(1,keepdims=True).clip(1e-9),yw)
np.savez('teacher3.npz',ids_lab=ids[keep],y_lab=(.35*t+.65*yw)[keep].astype(np.float32),ids_pool=np.array(P1+P2),p_pool=pp,dev=np.array(dv))
