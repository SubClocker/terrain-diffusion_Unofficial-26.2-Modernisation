"""One cloud of the model as a tile of the atlas: R distance to its surface, G sky seen, B how mixed with dry air, A cloud overhead. See make.py."""
import numpy as np, scipy.ndimage as nd, sys, json, ctypes as C, les
from les import lib,p,F,I
N,NZ=96,80; RNG=0.2     # tile, z cells, sd range (in radii)
def tile(fn,thr=0.03,keep=0.004,maxr=None,flip=False,log=True):
    f=np.load(fn); q=f['ql'].astype(np.float32)/65535*6; dx=float(f['dx']); n=q.shape[1]
    q=nd.gaussian_filter(q,0.55,mode=('nearest','wrap','wrap'))
    m=q>thr; c=nd.gaussian_filter(m.sum(0).astype(float),2,mode='wrap'); e=np.exp(2j*np.pi*np.arange(n)/n)
    sx=int(round(np.angle((c.sum(0)*e).sum())/2/np.pi*n)); sy=int(round(np.angle((c.sum(1)*e).sum())/2/np.pi*n)); q=np.roll(q,(n//2-sy,n//2-sx),(1,2)); m=q>thr
    lab,k=nd.label(m,np.ones((3,3,3))); sz=np.bincount(lab.ravel()); sz[0]=0; big=sz.max(); m=(sz>=keep*big)[lab]
    # the lowest full level is the base
    pr=m.sum((1,2)); k0=int(np.argmax(pr>0.25*np.median(pr[pr>0]))); kt=int(np.nonzero(pr>0)[0].max())
    yy,xx=np.nonzero(m.any(0)); w=m.sum(0)[yy,xx]; cx=0.5*(np.percentile(xx,.3)+np.percentile(xx,99.7)); cy=0.5*(np.percentile(yy,.3)+np.percentile(yy,99.7)); rr=np.hypot(xx-cx,yy-cy); R=np.percentile(rr,99.6)
    if maxr: R=min(R,maxr/dx)
    m[:k0]=False; q=np.where(nd.binary_dilation(m,iterations=2),q,0)
    sd=nd.distance_transform_edt(m)-nd.distance_transform_edt(~m); sd=np.where(sd>0,sd-0.5,sd+0.5).astype(np.float32)
    g=np.sqrt(sum(nd.sobel(q,a)**2 for a in range(3)))/32+1e-4; fine=np.clip((q-thr)/g,-1.2,1.2); near=np.abs(sd)<1.2; sd=np.where(near,0.5*sd+0.5*fine,sd); sd=nd.gaussian_filter(sd,0.5)
    dens=np.clip((q-thr)/0.25,0,1).astype(np.float32)*m
    rng=np.random.default_rng(0); nd_=28; u=(np.arange(nd_)+.5)/nd_; ph=np.arange(nd_)*2.39996; dirs=np.stack([np.sqrt(1-u*u)*np.cos(ph),np.sqrt(1-u*u)*np.sin(ph),u],1).astype(np.float32).copy()
    vis=np.zeros_like(dens); up=np.zeros_like(dens); d=np.ascontiguousarray(dens); lib.skyvis(I(d.shape[2]),I(d.shape[1]),I(d.shape[0]),p(d),p(vis),p(up),F(0.035*0.22*min(dx,30)),I(nd_),dirs.ctypes.data_as(les.P))
    zad=(np.arange(q.shape[0])-k0+0.5)*dx; ad=np.clip(1.9e-3*zad,0.12,5.)[:,None,None]
    ratio=nd.gaussian_filter(q*m,1.6)/np.maximum(nd.gaussian_filter(m.astype(np.float32),1.6),0.03)/ad; wisp=np.clip(1.15-ratio*2.2,0,1); wisp=nd.gaussian_filter(np.where(m,wisp,0),2.)/np.maximum(nd.gaussian_filter(m.astype(np.float32),2.),1e-3); wisp=np.where(nd.gaussian_filter(m.astype(np.float32),2.)>1e-3,wisp,0.5)
    H=(kt-k0+1.0); hw=R*1.08
    zs=k0-0.5-0.04*H+(np.arange(NZ)+0.5)/NZ*(1.10*H); ys=cy+((np.arange(N)+.5)/N*2-1)*hw; xs=cx+((np.arange(N)+.5)/N*2-1)*hw
    if flip: ys=ys[::-1]
    pad=int(hw)+4; Pz=lambda a,v:np.pad(a,((2,3),(pad,pad),(pad,pad)),constant_values=v)
    co=np.meshgrid(zs+2,ys+pad,xs+pad,indexing='ij'); s=max(1.0,hw*2/N)
    def rs(a,v): 
        a=Pz(a,v); 
        if s>1.15: a=nd.gaussian_filter(a,0.35*s)
        return nd.map_coordinates(a,co,order=1,mode='nearest')
    o=np.stack([np.clip(rs(sd,-40.)/R/RNG*0.5+0.5,0,1),np.clip(rs(vis,1.),0,1),np.clip(rs(wisp.astype(np.float32),.5),0,1),np.clip(rs(up,0.)/R/1.5,0,1)],-1)
    # keep the rim outside
    if log: print(fn,'R',round(R*dx),'H',round(H*dx),'asp',round(H/R,3),'fill',round(float((o[...,0]>.5).mean()),3),'wisp',round(float(o[...,2][o[...,0]>.5].mean()),2),flush=True)
    return (o*255+.5).astype(np.uint8),H/R
