from head import *
ids=[str(i) for i in np.load('ids_learn.npy')];dev=[str(i) for i in np.load('ids_dev.npy')];pool=np.load('ids_pool.npy');Y=Yof(ids);Yd=Yof(dev)
F=np.array([fold(i) for i in ids]);ns=[n for n in sys.argv[1:]]
LP=0;LD=0;LL=0;LF=0
for n in ns:
    X=np.load(f'f_{n}.npy');D=np.load(f'd_{n}.npy');Q=np.load(f'p_{n}.npy')
    f=fit(X,Y,3e-4);pd=f(D);rep('dev '+n[:20],dev,pd);LD=LD+np.log(pd+1e-6)
    p=np.zeros_like(Y)
    for k in range(5):p[F==k]=fit(X[F!=k],Y[F!=k],3e-4)(X[F==k])
    LL=LL+np.log(p+1e-6)
    f=fit(np.concatenate([X,D]),np.concatenate([Y,Yd]),3e-4) if '--dev' in sys.argv else f
    LP=LP+np.log(f(Q)+1e-6)
g=lambda l:(lambda q:q/q.sum(1,keepdims=True))(np.exp(l/len(ns)))
pd=g(LD);rep('dev ensemble',dev,pd);pl=g(LL);rep('learn cv',ids,pl);pp=g(LP)
import json
J=json.load(open('pool.json'));h=[J[i][0] for i in pool];b=[C[k] for k in pp.argmax(1)];m=pp.max(1)
print('pool',collections.Counter(b));print('conf>=.5',(m>=.5).mean(),'>=.8',(m>=.8).mean())
A=collections.defaultdict(list)
for x,y,c in zip(h,b,m):A[x].append(y)
for k,v in A.items():print(k,len(v),collections.Counter(v).most_common(5))
keep=[k for k,i in enumerate(ids+dev) if not i.endswith('-dim')];al=np.concatenate([pl,pd])[keep];ai=np.array(ids+dev)[keep]
np.savez('teacher.npz',ids_lab=ai,p_lab=al,p_pool=pp.astype(np.float32))
