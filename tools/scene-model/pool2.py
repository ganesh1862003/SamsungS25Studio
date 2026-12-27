"""7,000 more photos for the scenes scene_v1 was weak at: skies, parties, products and snow. Needs pos2.csv: the Open Images
human-verified training labels, as "image,class" lines, for the extra classes named here."""
import csv,random,json,collections,os
import io,urllib.request
from concurrent.futures import ThreadPoolExecutor
from PIL import Image,ImageOps
rnd=random.Random(12);D={r[0]:r[1] for r in csv.reader(open('cls.csv'))};I={}
for k,v in D.items():I.setdefault(v,k)
R=os.path.join(os.path.dirname(os.path.abspath(__file__)),'..','auto-scene-score','')
P=json.load(open('pool.json'));au=collections.Counter(v[1] for v in P.values())
ban={r['author'] for f in('sources-2.csv',) for r in csv.DictReader(open(R+f)) if r['author']}
by=collections.defaultdict(list)
for f in('pos.csv','pos2.csv'):
    for l in open(f):
        i,m=l.rstrip().split(',');by[D[m]].append(i)
hum=set()
for k in('Person','Man','Woman','Girl','Boy','Face','People','Child','Smile'):hum|=set(by.get(k,[]))
info={}
for r in csv.DictReader(open('trainimg.csv')):info[r['ImageID']]=(r['Author'],r['Title'][:80],r['OriginalLandingURL'],r['License'],r['Rotation'])
Q=dict(
EVENT=(2400,'Party,Birthday,Nightclub,Disco,Disc jockey,Balloon,Confetti,Wedding reception,Christmas tree,Christmas decoration,Christmas lights,Halloween,Halloween costume,Costume party,Party hat,Party supply,Wedding,Dance,Birthday cake,Event,Festival,Karaoke,Banquet,Prom,Rave,Music venue,Rock concert,Concert,Rehearsal dinner,Quinceañera,Baby shower,Bachelorette party,Ceremony,Carnival'),
SKY=(1700,'Sunset,Sunrise,Rainbow,Cumulus,Dusk,Afterglow,Dawn,Evening,Red sky at morning,Lightning,Thunderstorm,Horizon,Cloud,Sky,Sunlight,Sun'),
PRODUCT=(2600,'Watch,Sneakers,Footwear,High heels,Boot,Handbag,Bag,Headphones,Perfume,Cosmetics,Lipstick,Toy,Stuffed toy,Plush,Action figure,Figurine,Lego,Doll,Camera,Camera lens,Mobile phone,Smartphone,Gadget,Electronic device,Computer mouse,Computer keyboard,Game controller,Remote control,Sunglasses,Glasses,Eyewear,Wallet,Belt,Backpack,Suitcase,Umbrella,Hat,Necklace,Bracelet,Ring,Jewellery,Fashion accessory,Clock,Lamp,Light bulb,Candle,Vase,Teapot,Mug,Bottle,Tableware,Kitchen utensil,Pen,Office supplies,Stationery,Tool,Hammer,Wrench,Screwdriver,Scissors,Knife,Guitar,Musical instrument,Microphone,Loudspeaker,Radio,Audio equipment,Box,Coin,Soap,Product'),
SNOW=(300,'Snow,Winter,Blizzard,Freezing'))
out={}
for c,(N,ks) in Q.items():
    L=[]
    for x in ks.split(','):
        l=[i for i in dict.fromkeys(by.get(x,[])) if c!='PRODUCT' or i not in hum];rnd.shuffle(l);L.append((x,l))
    p=[0]*len(L);n=0;dead=0
    while n<N and dead<len(L):
        dead=0
        for k,(x,l) in enumerate(L):
            while p[k]<len(l):
                i=l[p[k]];p[k]+=1
                if i in info and i not in out and i not in P and info[i][0] not in ban and au[info[i][0]]<14:out[i]=(c,)+info[i]+(x,);au[info[i][0]]+=1;n+=1;break
            else:dead+=1
            if n>=N:break
    print(c,n,[(x,len(l)) for x,l in L if len(l)<30],flush=True)
json.dump(out,open('pool2.json','w'))
P=out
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
