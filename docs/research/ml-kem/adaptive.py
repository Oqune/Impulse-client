"""Python 3.9+. Exact arithmetic except for diagnostic logarithms."""
from collections import Counter
from math import comb, log2
from fractions import Fraction as F
from operator import add, mul

if not __debug__:
    raise RuntimeError("Run without -O")
q = 3329

def cbd(e):
    return {i-e:comb(2*e,i) for i in range(2*e+1)}

def err(d,x):
    m = 1 << d
    y = ((2*m*x+q)//(2*q))%m
    return ((2*q*y+m)//(2*m)-x+q//2)%q-q//2

def combine(a,b,op):
    out = Counter()
    for x,m in a.items():
        for y,n in b.items():
            out[op(x,y)] += m*n
    return out

def power(p,n):
    # Coefficients of P^n from P(P^n)' = nP'P^n.
    a = [p[i] for i in range(min(p),max(p)+1)]
    b = [a[0]**n]
    for j in range(1,n*(len(a)-1)+1):
        t = sum(((n+1)*i-j)*a[i]*b[j-i]
                for i in range(1,min(j+1,len(a))) if a[i])
        v,r = divmod(t,j*a[0])
        assert r==0 and v>=0
        b.append(v)
    assert b==b[::-1] and sum(b)==sum(a)**n
    return b

def upper(h): # dyadic upper bound for 2^(-h/100)
    a,b = 0,1<<400
    target = 1 << (40000-h)
    while b-a>1:
        m = (a+b)//2
        if m**100>=target: b=m
        else: a=m
    assert b**100>=target
    return F(b,1<<400)

def run(k,eta,du,dv,h,claim):
    s = cbd(eta)
    u = Counter(err(du,x) for x in range(q))
    p = combine(combine(s,s,mul),combine(s,combine(cbd(2),u,add),mul),add)
    assert all(p[i]==p[-i] for i in p)
    b = power(p,256*k)
    den = sum(b)*16*q
    mid = len(b)//2
    tail = {}
    t = 0
    for j in range(mid,710,-1):
        t += b[mid+j]
        if j<=950: tail[j]=t
    def prob(counts):
        return F(sum(n*m*tail[j-x] for j,n in counts.items()
                     for x,m in cbd(2).items()),den)
    hist = [Counter() for _ in range(3)]
    for x in range(q):
        c,d = err(dv,x),err(dv,(x+1665)%q)
        pos,neg = (833-c,832-d),(833+c,833+d)
        for i in (0,1): hist[i].update([pos[i],neg[i]])
        hist[2].update([min(pos),min(neg)])
    a,both1,joint = map(prob,hist)
    assert max(a,both1)<=joint<a+both1
    total=256*(joint+upper(h))
    print(k, 'ideal bits (0,1,union), final bits:',
          *[-log2(float(x)) for x in (a,both1,joint,total)])
    assert total < upper(claim) - F(1,1<<400)
    print("certified exponent at least", claim,"hundredths")
    return total

if __name__=='__main__':
    run(2,3,10,4,15569,13886)
    run(3,2,10,4,17626,16478)
    run(4,2,11,5,23768,17487)
