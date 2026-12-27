import numpy as np
from PIL import Image
from concurrent.futures import ProcessPoolExecutor
S=256
def g(p):return np.asarray(Image.open(p).convert('RGB').resize((S,S),Image.BILINEAR if 'pool' in p else Image.BOX))
if __name__=='__main__':
    t=np.load('teacher3.npz');ps=[f'lab/{i}.jpg' for i in t['ids_lab']]+[f'pool/{i}.jpg' for i in t['ids_pool']]
    a=np.lib.format.open_memmap('c_all3.npy','w+',np.uint8,(len(ps),S,S,3))
    with ProcessPoolExecutor(4) as e:
        for k,x in enumerate(e.map(g,ps,chunksize=64)):a[k]=x
    a.flush();print(a.shape)
