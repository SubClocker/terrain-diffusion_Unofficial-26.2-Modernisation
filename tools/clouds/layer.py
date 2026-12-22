"""The model of a thin moist layer that overturns: altocumulus and stratocumulus seen from above. See make.py."""
import numpy as np, scipy.fft as sf, ctypes as C, sys, time, os
from les import lib,p,P,F,I,W
def run(name,n=192,nz=28,dx=30.,z1=240.,z2=600.,T=2400.,dt=6.,Q=4e-3,sat=0.55,dq=0.6,shear=0.,seed=1,snaps=(1200,1800,2400),free=5.0,inv=8.0,rough=0.02,mean=None):
    """an elevated, conditionally unstable layer z1..z2 (metres) between stable air, cooled at its top and warmed at its base
    (Q K/s in one cell); sat: how far up the layer the air saturates (0..1); shear: m/s across the layer"""
    N=(nz,n,n); z=dx*(np.arange(nz)+.5); rng=np.random.default_rng(seed); f32=lambda a:np.ascontiguousarray(a,dtype=np.float32)
    th0=305.+free*1e-3*np.minimum(z-z1,0)+inv*1e-3*np.maximum(z-z2,0); zs=z+3500.; pr=1e5*(1-9.81*zs/(1004*300.))**(1004/287.); ex=(pr/1e5)**(287/1004.); Tk=th0*ex
    es=lambda T:611.2*np.exp(17.67*(T-273.15)/(T-29.65)); qs=0.622*es(Tk)/(pr-0.378*es(Tk))
    qm=np.interp(z1+sat*(z2-z1),z,qs); s1=np.clip((z-z1)/60.+.5,0,1); s2=np.clip((z2-z)/60.+.5,0,1); inl=s1*s2; qv0=qm*(inl+(1-inl)*dq)
    th0,qv0,ex,pr=map(f32,(th0,qv0,ex,pr)); one=np.ones(N,np.float32); th=one*th0[:,None,None]+rough*rng.standard_normal(N).astype(np.float32)*inl[:,None,None].astype(np.float32); qt=one*qv0[:,None,None]
    lay=np.clip((z-z1)/(z2-z1),-0.3,1.3)-0.5; S=f32(shear*lay); u=one*S[:,None,None]; v=np.zeros(N,np.float32); w=np.zeros(N,np.float32); ql=np.zeros(N,np.float32)
    ct=int(z2/dx)-1; cb=int(z1/dx)+1; damp=np.maximum(np.clip(1-z/(3*dx),0,1),np.clip((z-z[-1]+3*dx)/(3*dx),0,1)).astype(np.float32); t=0; out=[]; snaps=list(snaps); t0=time.time()
    while t<T:
        noise=rng.standard_normal((2,n,n)).astype(np.float32); th[ct]-=dt*Q*(1+.3*noise[0]); th[cb]+=dt*Q*(1+.3*noise[1]); qt[ct-1:ct+1]+=0
        fs=[u,v,w,th,qt]; g=[np.empty(N,np.float32) for _ in fs]
        lib.advect(I(n),I(n),I(nz),I(5),(P*5)(*[p(a) for a in fs]),(P*5)(*[p(a) for a in g]),p(u),p(v),p(w),F(dt/dx)); u,v,w,th,qt=g
        lib.moist(I(n),I(n),I(nz),p(th),p(qt),p(ql),p(w),p(th0),p(qv0),p(ex),p(pr),F(dt)); w-=w.mean((1,2))[:,None,None]
        d=(1-dt/30.*damp)[:,None,None]; w*=d; v*=d; u+=(S[:,None,None]-u.mean((1,2))[:,None,None])*(dt/300.)
        # (the mean state held: the layer lasts)
        th+=((th0-th.mean((1,2)))*(dt/900.))[:,None,None].astype(np.float32); qt+=((qv0-qt.mean((1,2)))*(dt/900.))[:,None,None].astype(np.float32)
        U,V,Wh=[sf.rfftn(a,workers=W) for a in (u,v,w)]; lib.project(I(n),I(n),I(nz),*[a.ctypes.data_as(P) for a in (U,V,Wh)]); u,v,w=[np.ascontiguousarray(sf.irfftn(a,s=N,workers=W)) for a in (U,V,Wh)]
        t+=dt
        if snaps and t>=snaps[0]:
            snaps.pop(0); lwp=ql.sum(0)*dx*1e3; print(name,t,'cover',round(float((lwp>1.5).mean()),2),'lwp',round(float(lwp.mean()),1),round(float(lwp.max()),1),'w',round(float(w.max()),2),round(time.time()-t0),flush=True); np.savez_compressed(f'L_{name}_{int(t)}.npz',lwp=lwp.astype(np.float32),ql=(np.clip(ql*1e3/2,0,1)*65535).astype(np.uint16),w=w[(ct+cb)//2].astype(np.float32),dx=dx)
