"""Cirrus seen from below, as the fall of ice makes them: generating cells near the top of the layer shed crystals, which
fall into slower air and trail behind (the lag grows with the square of the fall), crystals of different sizes at
different speeds, while the layer's turbulence draws the trails out into threads. See make.py."""
import numpy as np, scipy.fft as sf, scipy.ndimage as nd
LX,LY=72000.,24000.                       # the picture: along the wind, across it (metres)
def field(rng,n,lo,hi,slope,aniso=1.0):
    """a random periodic field of features between lo and hi metres, its power falling as k^slope, mean 0, rms 1"""
    kx=np.fft.rfftfreq(n,LX/n)[None]*aniso; ky=np.fft.fftfreq(n,LY/n)[:,None]; k=np.hypot(kx,ky); k[0,0]=1
    a=k**((slope-1)/2)*np.exp(-(k*lo)**2)*(1-np.exp(-(k*hi)**2)); a[0,0]=0
    f=sf.irfft2(sf.rfft2(rng.standard_normal((n,n)))*a,s=(n,n)); return ((f-f.mean())/f.std()).astype(np.float32)
def flow(rng,n,lo,hi,rms):
    kx=np.fft.rfftfreq(n,LX/n)[None]; ky=np.fft.fftfreq(n,LY/n)[:,None]; k=np.hypot(kx,ky); k[0,0]=1
    a=k**((-5/3-1)/2)/k*np.exp(-(k*lo)**2)*(1-np.exp(-(k*hi)**2)); a[0,0]=0
    p=sf.rfft2(rng.standard_normal((n,n)))*a; u=sf.irfft2(1j*ky*p,s=(n,n)); v=sf.irfft2(-1j*kx*p,s=(n,n)); s=rms/np.sqrt((u*u+v*v).mean()/2)
    return (u*s).astype(np.float32),(v*s).astype(np.float32)
def trails(src,uv,shear,fall,life,steps,turn=0.,speeds=(0.65,1.,1.5),wts=(.3,.4,.3),grow=0.):
    """src: where ice forms (per second); uv the turbulence (m/s); shear 1/s; fall m/s; life s: the trails' e-folding time"""
    n=src.shape[0]; dx,dy=LX/n,LY/n; yy,xx=np.mgrid[0:n,0:n].astype(np.float32); out=np.zeros((n,n),np.float32); T=2.6*life; dt=T/steps
    tap=lambda f,X,Y:nd.map_coordinates(f,[Y%n,X%n],order=1,mode='grid-wrap',prefilter=False)
    for sp,wt in zip(speeds,wts):
        X=xx.copy(); Y=yy.copy()
        for i in range(steps):
            t=(i+.5)*dt; w=np.exp(-t/life*(0.6+0.4*sp))*dt/life; out+=wt*w*tap(src,X,Y)
            lag=shear*fall*sp*t                                    # slower by this than the layer the cells drift in
            u=tap(uv[0],X,Y); v=tap(uv[1],X,Y); X+=(lag+u)*dt/dx; Y+=(turn*lag*(t/T)+v)*dt/dy
    return out
def down(a,m): n=a.shape[0]; k=n//m; return a.reshape(m,k,m,k).mean((1,3))
def norm(a,p=99.3): a=np.clip(a/np.percentile(a,p),0,1); return a
def fibratus(n):
    """cells in patches, long-lived trails combed far along the wind, splayed by the larger eddies"""
    rng=np.random.default_rng(5)
    pat=np.clip(field(rng,n,1500,12000,-3)*0.7+field(rng,n,500,24000,-2,3.)*.6-0.25,0,None)
    cell=np.clip(field(rng,n,60,900,-.9,1.4)-0.7,0,None)
    return trails(cell*pat,flow(rng,n,2200,16000,.42),.0085,.8,2000.,130,turn=.12)
def uncinus(n):
    """few, strong, separate cells; the trails hook"""
    rng=np.random.default_rng(6)
    pat=np.clip(field(rng,n,1200,9000,-2.5)-0.6,0,None); cell=np.clip(field(rng,n,110,1800,-1.4)-1.5,0,None); a=cell*np.clip(pat*2,0,1)
    return trails(a,flow(rng,n,1500,12000,.4),.0095,.9,1500.,140,turn=.45)+.06*nd.gaussian_filter(a,2,mode='wrap')
def spissatus(n):
    """dense, matted patches with frayed rims"""
    rng=np.random.default_rng(7)
    pat=np.clip(field(rng,n,500,12000,-2.6,1.6)*1.1-0.2,0,None); cell=np.clip(field(rng,n,90,2500,-1.5)+0.1,0,None)
    return trails(cell*pat,flow(rng,n,700,9000,.9),.007,.8,1200.,90,turn=.2)
def threads(n):
    """the finest, everywhere, to go on with nearer than the picture resolves"""
    rng=np.random.default_rng(8); cell=np.clip(field(rng,n,40,260,-.4)-1.0,0,None)
    return trails(cell,flow(rng,n,1500,9000,.25),.009,.8,1500.,120)
KINDS=[fibratus,uncinus,spissatus,threads]
def make(k,n=1152,m=384): return norm(down(KINDS[k](n),m)).astype(np.float32)
if __name__=='__main__':
    import sys
    k=int(sys.argv[1]); np.save(f'ci{k}.npy',make(k))
