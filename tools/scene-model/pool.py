import csv,random,json,collections,os,io,urllib.request,sys
from concurrent.futures import ThreadPoolExecutor
from PIL import Image,ImageOps
from want import Q,I
rnd=random.Random(11)
if not os.path.exists('pool.json'):
    by=collections.defaultdict(list)
    for l in open('pos.csv'):
        i,m=l.rstrip().split(',');by[m].append(i)
    info={}
    for r in csv.DictReader(open('trainimg.csv')):info[r['ImageID']]=(r['Author'],r['Title'][:80],r['OriginalLandingURL'],r['License'],r['Rotation'])
    print(len(info));N=collections.defaultdict(lambda:550,PRODUCT=1300,DRINK=800,CITYSCAPE=800,SNOW=600,PLANT=700,BUILDING=700,GENERAL=1200,GROUP=700,PERSON=700,SCREEN=700,EVENT=700,STREET=600,SPORT=500,ANIMAL=600)
    au=collections.Counter();out={}
    for c,l in Q.items():
        L=[by[I[x]] for x in l if x in I and by[I[x]]]
        for x in L:rnd.shuffle(x)
        p=[0]*len(L);n=0;dead=0
        while n<N[c] and dead<len(L):
            dead=0
            for k in range(len(L)):
                while p[k]<len(L[k]):
                    i=L[k][p[k]];p[k]+=1
                    if i in info and i not in out and au[info[i][0]]<12:out[i]=c;au[info[i][0]]+=1;n+=1;break
                else:dead+=1
                if n>=N[c]:break
        print(c,n,flush=True)
    json.dump({i:(c,)+info[i] for i,c in out.items()},open('pool.json','w'))
P=json.load(open('pool.json'));os.makedirs('pool',exist_ok=True)
def g(i):
    o=f'pool/{i}.jpg'
    if os.path.exists(o):return 1
    for a in range(3):
        try:
            im=Image.open(io.BytesIO(urllib.request.urlopen(f'https://open-images-dataset.s3.amazonaws.com/train/{i}.jpg',timeout=30).read())).convert('RGB')
            im=ImageOps.fit(im,(640,480) if im.width>=im.height else (480,640),Image.LANCZOS).resize((448,336) if im.width>=im.height else (336,448),Image.LANCZOS);im.save(o,quality=92);return 1
        except Exception as e:pass
    return 0
with ThreadPoolExecutor(24) as e:print(len(P),sum(e.map(g,P)))
