import numpy as np
from PIL import Image
from concurrent.futures import ProcessPoolExecutor
S=256
def g(p):return np.asarray(Image.open(p).convert('RGB').resize((S,S),Image.BILINEAR if 'pool' in p else Image.BOX))
if __name__=='__main__':
    import csv
    lab=sorted({str(i).removesuffix('-dim') for f in('ids_learn.npy','ids_dev.npy') for i in np.load(f)});np.save('ids_lab.npy',lab)
    pool=list(np.load('ids_pool.npy'))
    for n,ps in(('lab',[f'lab/{i}.jpg' for i in lab]),('pool',[f'pool/{i}.jpg' for i in pool])):
        a=np.lib.format.open_memmap(f'c_{n}.npy','w+',np.uint8,(len(ps),S,S,3))
        with ProcessPoolExecutor(2) as e:
            for k,x in enumerate(e.map(g,ps,chunksize=64)):a[k]=x
        a.flush();print(n,a.shape)
