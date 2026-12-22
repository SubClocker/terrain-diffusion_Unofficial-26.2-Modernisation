"""The model of single cumulus clouds (les.c does the heavy part), and quick pictures of what it grew. See make.py."""
import ctypes as C, json, os, subprocess, sys, time
import numpy as np, scipy.fft as sf
HERE=os.path.dirname(os.path.abspath(__file__)); SO=os.path.join(os.environ.get('CLOUDS_WORK','.'),'libles_c.so')
if not os.path.exists(SO): subprocess.check_call(['gcc','-O3','-march=native','-ffast-math','-fopenmp','-shared','-fPIC','-o',SO,os.path.join(HERE,'les.c'),'-lm'])
lib=C.CDLL(os.path.abspath(SO)); P=C.POINTER(C.c_float); F=C.c_float; I=C.c_int
p=lambda a:a.ctypes.data_as(P)
W=int(os.environ.get('OMP_NUM_THREADS','4'))
def run(name,n=96,nz=None,L=4000.,zb=-400.,gam=3.6,zi=2500.,gami=9.,rh=0.6,shear=0.,srcs=((0,0,500.,1.0),),T=1500.,dt=4.,seed=1,snaps=(600,900,1200,1500),conf=0.002,qexc=1.0,thexc=0.6,rhdry=None,pulse=240.,tail=True,preview=True,off=None,rhtop=None):
    """srcs: x,y,radius (m),strength of warm moist patches under the base; gam K/km; z axis first in arrays"""
    dx=L/n; nz=nz or n; N=(nz,n,n); z=zb+dx*(np.arange(nz)+0.5); rng=np.random.default_rng(seed)
    # environment: mixed layer to the base (z = 0), then conditionally unstable, an inversion at zi
    th0=298.+np.where(z>0,gam*1e-3*np.minimum(z,zi)+gami*1e-3*np.maximum(z-zi,0),0.); zs=z+1000.
    pr=1e5*(1-9.81*zs/(1004*300.))**(1004/287.); ex=(pr/1e5)**(287/1004.); Tk=th0*ex
    es=lambda T:611.2*np.exp(17.67*(T-273.15)/(T-29.65)); qs=0.622*es(Tk)/(pr-0.378*es(Tk))
    kb=int(-zb/dx); qb=np.interp(0,z,qs)           # saturation at the base: the mixed layer's plume just saturates there
    rhs=rh if rhtop is None else rh+(rhtop-rh)*np.clip(z/5000.,0,1); rhz=np.where(z<0,0,rhs+(0.0 if rhdry is None else (rhdry-rh)*np.clip((z-zi)/300.,0,1)))
    qv0=np.where(z<0,qb*0.93,qs*rhz+(qb*0.93-qs*rhz)*np.exp(-np.maximum(z,0)/120.)*0.5)
    f32=lambda a:np.ascontiguousarray(a,dtype=np.float32)
    th0,qv0,ex,pr=map(f32,(th0,qv0,ex,pr))
    ones=np.ones(N,np.float32); th=ones*th0[:,None,None]; qt=ones*qv0[:,None,None]; del ones
    amb=0.05*rng.standard_normal(N).astype(np.float32); th+=amb*(z<200)[:,None,None]; 
    S=f32(shear*1e-3*(np.maximum(z,0)-0.4*max(zi,1000)))   # m/s, mean wind relative to a point part way up
    S=S*np.clip((z[-1]-z)/(0.15*(z[-1]-z[0])),0,1).astype(np.float32)
    u=np.zeros(N,np.float32)+S[:,None,None]; v=np.zeros(N,np.float32); w=np.zeros(N,np.float32); ql=np.zeros(N,np.float32)
    x=(np.arange(n)+0.5)*dx-L/2; X,Y=np.meshgrid(x,x); damp=f32(np.clip((z-(z[-1]-0.12*(z[-1]-z[0])))/(0.12*(z[-1]-z[0])),0,1)); dampb=f32(np.clip(1-(z-z[0])/(2.5*dx),0,1))
    srcz=f32(np.clip(1-(z-z[0])/(0.75*-zb),0,1))
    out=[]; t=0; step=0; ph=rng.uniform(0,6.28,(len(srcs),6)); t0=time.time(); snaps=list(snaps); drift=0.
    while t<T:
        # sources: patches that wander and pulse, broken up by noise
        m=np.zeros((n,n),np.float32)
        for (sx,sy,sr,ss),pp in zip(srcs,ph):
            cx=sx+0.35*sr*np.sin(t/310.+pp[0])+0.2*sr*np.sin(t/97.+pp[1]); cy=sy+0.35*sr*np.sin(t/270.+pp[2])+0.2*sr*np.sin(t/113.+pp[3])
            a=ss*(0.65+0.5*np.sin(2*np.pi*t/pulse+pp[4])+0.2*np.sin(2*np.pi*t/(0.41*pulse)+pp[5])); life=np.clip((off-t)/120.+1,0,1) if off else (np.clip(1.15-t/(0.8*T),0,1) if tail else 1)
            # (irregular outline)
            r=np.hypot(X-cx,Y-cy); an=np.arctan2(Y-cy,X-cx); rr=sr*(1+0.25*np.sin(2*an+pp[0]+t/200.)+0.18*np.sin(3*an+pp[1]-t/170.)+0.12*np.sin(5*an+pp[2]+t/90.))
            m+=np.float32(max(a,0)*life)*np.exp(-(r/rr)**4).astype(np.float32)
        nz2=rng.standard_normal((8,8)).astype(np.float32); nn=sf.irfft2(np.pad(sf.rfft2(rng.standard_normal((n,n)).astype(np.float32))[:, :],((0,0),(0,0)))*np.exp(-((np.minimum(np.arange(n),n-np.arange(n))[:,None]**2+np.arange(n//2+1)[None]**2)/(L/300.)**2)),s=(n,n)); nn/=nn.std()+1e-9
        m=np.clip(m*(1+0.35*nn),0,1.6).astype(np.float32); k=dt/60.
        kk=np.nonzero(srcz>0)[0]
        for q in kk:
            a=np.minimum(k*srcz[q]*m,1); th[q]+=a*(th0[q]+thexc*np.minimum(m,1.2)-th[q])*(m>0.02); qt[q]+=a*(qb*(1+0.02*0)+qexc*1e-3*np.minimum(m,1.2)-qt[q])*(m>0.02)
        s=F(dt/dx); fs=[u,v,w,th,qt]; g=[np.empty(N,np.float32) for _ in fs]
        lib.advect(I(n),I(n),I(nz),I(5),(P*5)(*[p(a) for a in fs]),(P*5)(*[p(a) for a in g]),p(u),p(v),p(w),s); u,v,w,th,qt=g
        lib.moist(I(n),I(n),I(nz),p(th),p(qt),p(ql),p(w),p(th0),p(qv0),p(ex),p(pr),F(dt))
        if conf>0: lib.confine(I(n),I(n),I(nz),p(u),p(v),p(w),F(dx),F(dt),F(conf))
        d=1-dt/20.*np.maximum(damp,dampb); w*=d[:,None,None]; u-=(u-S[:,None,None])*(1-d)[:,None,None]; v*=d[:,None,None]
        th+=(th0[:,None,None]-th)*(dt/60.*damp)[:,None,None]
        U,V,Wh=[sf.rfftn(a,workers=W) for a in (u,v,w)]; lib.project(I(n),I(n),I(nz),*[a.ctypes.data_as(P) for a in (U,V,Wh)])
        u,v,w=[np.ascontiguousarray(sf.irfftn(a,s=N,workers=W)) for a in (U,V,Wh)]
        t+=dt; step+=1
        if snaps and t>=snaps[0]:
            snaps.pop(0); cl=ql>1e-5; print(name,'t',t,'top',round(float(z[np.nonzero(cl.any((1,2)))[0].max()]) if cl.any() else 0),'wmax',round(float(w.max()),1),'qlmax',round(float(ql.max()*1e3),2),'frac',round(float(cl.mean()),3),'s',round(time.time()-t0),flush=True)
            out.append((t,ql[kb-1:].copy())); np.savez_compressed(f'q_{name}_{int(t)}.npz',ql=np.clip(ql[max(kb-2,0):]*1e3/6*65535,0,65535).astype(np.uint16),z=z[max(kb-2,0):],dx=dx)
    return out,dx
def shots(fn,suns=((0.5,-0.5,0.7),)):
    from PIL import Image
    f=np.load(fn); q=f['ql'].astype(np.float32)/65535*6; dx=float(f['dx']); d=np.clip((q-0.04)/0.15,0,1).astype(np.float32)*0.04*dx
    # roll the cloud's middle to the domain's
    c=q.sum(0); n=c.shape[0]; e=np.exp(2j*np.pi*np.arange(n)/n); sx=int(round(np.angle((c.sum(0)*e).sum())/2/np.pi*n)); sy=int(round(np.angle((c.sum(1)*e).sum())/2/np.pi*n)); d=np.ascontiguousarray(np.roll(d,(n//2-sy,n//2-sx),(1,2)))
    ims=[]
    for v in (d,np.ascontiguousarray(np.rot90(d,1,(1,2)))):
        nz,ny,nx=v.shape; im=np.zeros((nz,nx),np.float32); al=im.copy(); s=np.array(suns[0]); s/=np.linalg.norm(s); lib.preview(I(nx),I(ny),I(nz),p(v),p(im),p(al),F(s[0]),F(s[1]),F(s[2]))
        sky=np.array([.22,.42,.75])[None,None]*np.linspace(1.5,.8,nz)[:,None,None]; rgb=im[...,None]*np.array([1,1,1.02])+(1-al)[...,None]*sky; ims.append(np.clip(rgb[::-1],0,1)**(1/2.2))
    return Image.fromarray((np.concatenate(ims,1)*255).astype(np.uint8))
