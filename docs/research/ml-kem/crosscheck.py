"""Independent numerical diagnostic only. Requires numpy."""
import numpy as np
from itertools import product
from math import log2
q=3329
def rounding(d):
    x=np.arange(q)
    m=2**d
    return np.floor(np.floor(x*m/q+0.5)*q/m+0.5).astype(int)-x

def cbd(e):
    return [sum(bits)-e for bits in product([0,1],repeat=2*e)]

def law(a):
    w=np.bincount(a-a.min()).astype(np.longdouble)
    return w/w.sum()

for k in (2,3,4):
    a=np.array(cbd(3 if k==2 else 2))
    t=np.array(cbd(2))
    u=rounding(11 if k==4 else 10)
    r=law(np.multiply.outer(a,a).ravel())
    s=law(np.multiply.outer(-a,np.add.outer(t,u)).ravel())
    step=np.convolve(r,s)
    dist=law(t)
    for _ in range(256*k):
        dist=np.convolve(dist,step)
    assert abs(dist.sum()-1)<1e-12
    c=rounding(5 if k==4 else 4)
    d=np.roll(c,-1665)
    assert max(abs(c))<=104
    # Directly enumerate the failure sets, including 950 and beyond.
    mid=len(dist)//2
    total=dist[:mid-950].sum()+dist[mid+951:].sum()
    for z in range(-950,951):
        union=(abs(z+c)>832) | (z+d < -832) | (z+d>831)
        total+=dist[mid+z]*union.sum()/q
    print(k,-log2(total))
