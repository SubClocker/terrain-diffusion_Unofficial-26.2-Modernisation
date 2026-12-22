#!/usr/bin/env python3
"""The breaking wave of the mod's surf (src/client/resources/td_surf/breaker.bin, read by BreakerTable).

Fully nonlinear potential flow of a solitary wave that shoals and overturns on a plane slope: the mixed Eulerian-Lagrangian
method (Longuet-Higgins and Cokelet 1976) with Cauchy's integral for beta = phi + i psi (Vinje and Brevig 1981) on linear
elements, set up like Grilli, Svendsen and Subramanya (1997, J. Waterway Port Coastal Ocean Eng. 123, 102-112); the wave
is Grimshaw's (1971) third-order one. g = 1 and the offshore depth = 1.

usage: breaking_wave.py breaker.bin [H0 [slope 1:n [end depth]]]     (0.45 15 0.08; needs numpy and scipy, some minutes)

The surface is stored at fixed stages p, 0 when the face first stands vertical and 1 as the jet touches down, as 34 points
(10 over the back, 7 along the lip, 8 back under it, 9 down the face) in units of the wave's height there.
"""
import struct
import sys

import numpy as np
from scipy.interpolate import CubicSpline

OUT=sys.argv[1]
H0,SL,h1=[float(v) for v in (sys.argv[2:]+['0.45','15','0.08'][len(sys.argv)-2:])]
XL=-16.0; X0=-6.0; XS=(1-h1)*SL; XR=XS+4.0   # the tank's ends, the wave's first place, the slope's end and the shelf's

def bed(x): return np.where(x<0,-1.0,np.where(x<XS,-1+x/SL,-h1))
# solitary wave (third order, Grimshaw 1971): elevation and surface velocity potential
def soliton(x):
    e=H0; a=np.sqrt(0.75*e)*(1-5/8*e+71/128*e*e); s=1/np.cosh(a*(x-X0)); t=np.tanh(a*(x-X0))
    eta=e*s**2-0.75*e**2*s**2*t**2+e**3*(5/8*s**2*t**2-101/80*s**4*t**2)
    y=1+eta
    u=e*s**2-e**2*(-0.25*s**2+s**4+y**2*(1.5*s**2-2.25*s**4))-e**3*(19/40*s**2+0.2*s**4-1.2*s**6+y**2*(-1.5*s**2-3.75*s**4+7.5*s**6)+y**4*(-3/8*s**2+45/16*s**4-45/16*s**6))
    v=np.sqrt(3*e)*y*t*(e*s**2-e**2*(3/8*s**2+2*s**4+y**2*(0.5*s**2-1.5*s**4)))
    return eta,u,v
def walls(zf):
    yl=np.linspace(zf[-1].imag,-1,12)[1:]; left=XL+1j*yl
    xb=np.concatenate([np.arange(XL+0.2,0,0.2),np.linspace(0,XS,int(XS/0.15)+1),np.arange(XS+0.15,XR-0.05,0.15)])
    b=xb+1j*bed(xb)
    yr=np.linspace(-h1,zf[0].imag,3)[:-1]; right=XR+1j*yr
    return np.concatenate([left,b,right])
def solve(zf,phi):
    zw=walls(zf); z=np.concatenate([zf,zw]); n=len(z); nf=len(zf)
    zj=z; zm=np.roll(z,1); zp=np.roll(z,-1)
    d=zj[None,:]-z[:,None]                                  # z_j - z_k
    with np.errstate(all='ignore'):
        L=np.log(np.roll(d,-1,1)/d)                          # ln((z_{j+1}-z_k)/(z_j-z_k)), element j..j+1
    idx=np.arange(n)
    # the two elements that meet at z_k: principal value, together ln|z_{k+1}-z_k|/|z_{k-1}-z_k| + i*angle inside
    L[idx,idx]=0; L[idx,(idx-1)%n]=0
    dz=zp-zj                                                 # element j
    # integral over element j of beta/(z-z_k): beta linear
    #  = beta_{j+1}-beta_j + (beta_j + (z_k-z_j)/dz_j (beta_{j+1}-beta_j)) L_kj
    r=(z[:,None]-zj[None,:])/dz[None,:]
    A=np.zeros((n,n),complex)
    A+= (1-r)*L                                               # coefficient of beta_j
    A+= np.roll(r*L,1,1)                                      # coefficient of beta_{j+1}
    ang=np.angle((zm-zj)/(zp-zj))%(2*np.pi)                   # interior angle
    # principal value: ln((z_{k+1}-z_k)/(z_{k-1}-z_k)) taken through the inside
    A[idx,idx]+= np.log(np.abs(zp-zj)/np.abs(zm-zj)) - 1j*ang
    # known: phi on surface, psi=0 on walls
    M=np.zeros((n,n)); rhs=np.zeros(n)
    fs=np.zeros(n,bool); fs[:nf]=True
    # contribution: A*(phi+i psi); real: Ar phi - Ai psi ; imag: Ai phi + Ar psi
    Ar,Ai=A.real,A.imag
    M[np.ix_(fs,fs)]=-Ai[np.ix_(fs,fs)]; M[np.ix_(fs,~fs)]=Ar[np.ix_(fs,~fs)]
    rhs[fs]=-Ar[np.ix_(fs,fs)]@phi
    M[np.ix_(~fs,fs)]=Ar[np.ix_(~fs,fs)]; M[np.ix_(~fs,~fs)]=Ai[np.ix_(~fs,~fs)]
    rhs[~fs]=-Ai[np.ix_(~fs,fs)]@phi
    # corners: psi=0 where the surface meets the walls
    for c in (0,nf-1): M[c]=0; M[c,c]=1; rhs[c]=0
    s=np.linalg.solve(M,rhs)
    return phi+1j*s[:nf]
def dd(f):
    g=np.empty_like(f); g[2:-2]=(f[:-4]-8*f[1:-3]+8*f[3:-1]-f[4:])/12
    g[1]=(f[2]-f[0])/2; g[-2]=(f[-1]-f[-3])/2; g[0]=(-3*f[0]+4*f[1]-f[2])/2; g[-1]=(3*f[-1]-4*f[-2]+f[-3])/2
    return g
def rhs(zf,phi):
    b=solve(zf,phi); w=dd(b)/dd(zf); q=np.conj(w)
    q[0]=1j*q[0].imag; q[-1]=1j*q[-1].imag
    return q, 0.5*np.abs(q)**2-zf.imag, b
def smooth(f):
    g=f.copy(); g[2:-2]=(-f[:-4]+4*f[1:-3]+10*f[2:-2]+4*f[3:-1]-f[4:])/16; return g
def regrid(zf,phi,ds_fine,wide):
    s=np.concatenate([[0],np.cumsum(np.abs(np.diff(zf)))]); ic=np.argmax(zf.imag); xc=zf[ic].real
    CSx=CubicSpline(s,zf.real); CSy=CubicSpline(s,zf.imag); CSp=CubicSpline(s,phi)
    ss=np.linspace(0,s[-1],4000); x=CSx(ss)
    ds=ds_fine+(0.12-ds_fine)*np.clip((np.abs(x-xc+0.0)-wide)/2.0,0,1)
    c=np.concatenate([[0],np.cumsum(0.5*(1/ds[1:]+1/ds[:-1])*np.diff(ss))]); n=int(c[-1])+1
    t=np.interp(np.linspace(0,c[-1],n),c,ss)
    z=CSx(t)+1j*CSy(t); return z,CSp(t)
def simulate(zf,phi):
    t=0; k=0; snaps=[]
    zf,phi=regrid(zf,phi,0.06,1.5)
    while t<40:
        q,p,b=rhs(zf,phi)
        ds=np.abs(np.diff(zf)); vmax=np.abs(q).max()
        front=np.min(np.diff(zf.real[::-1]))  # left to right: negative when overturned
        ic=np.argmax(zf.imag); 
        dt=min(0.05,0.3*np.min(ds/np.maximum(np.abs(np.diff(q)),1e-3)), 0.9*np.min(ds)/max(vmax,0.5))
        snaps.append((t,zf.copy(),phi.copy(),q.copy()))
        if k%20==0: print(f"{k} t={t:.3f} crest {zf[ic].real:.3f} {zf[ic].imag:.4f} dt={dt:.4f}",flush=True)
        k1,p1=q,p
        k2,p2,_=rhs(zf+dt/2*k1,phi+dt/2*p1); k3,p3,_=rhs(zf+dt/2*k2,phi+dt/2*p2); k4,p4,_=rhs(zf+dt*k3,phi+dt*p3)
        zf=zf+dt/6*(k1+2*k2+2*k3+k4); phi=phi+dt/6*(p1+2*p2+2*p3+p4); t+=dt; k+=1
        if k%6==0: zf=smooth(zf); phi=smooth(phi)
        steep=np.max(np.abs(np.diff(zf.imag))/np.maximum(np.diff(-zf.real),1e-3)) if front>0 else 9
        if front>0 and k%10==0: zf,phi=regrid(zf,phi,0.06 if steep<0.6 else 0.03,1.6)
        # stop when the jet meets the surface ahead: a node beyond the crest whose height is below the surface under it
        if front<0:
            # surface as polyline right to left; find self approach: tip = local max x of overturned part
            x=zf.real; i=np.arange(1,len(x)-1); tips=i[(x[i]>x[i-1])&(x[i]>=x[i+1])]
            if len(tips):
                tip=tips[np.argmax(zf.imag[tips])]; 
                under=[j for j in range(0,tip-1) if (x[j]-x[tip])*(x[j+1]-x[tip])<=0]
                if under and zf[tip].imag-zf[under[-1]].imag<0.004: print('touch',t); break
        if not np.isfinite(zf).all(): print('nan'); break
        if k>4000 or dt<4e-4: print('stop',t,dt); break
    return snaps

xf=np.linspace(XR,XL,int((XR-XL)/0.1)+1)          # surface right to left (boundary anticlockwise)
eta,u,v=soliton(xf); zf=xf+1j*eta
dphi=0.5*(u[1:]+u[:-1])*np.diff(xf)+0.5*(v[1:]+v[:-1])*np.diff(eta)
phi=np.concatenate([[0],np.cumsum(dphi)]); phi-=phi[-1]

# --- the stages ---
REAR,TOP,UNDER,FACE=10,7,8,9
S=simulate(zf,phi)
t=np.array([s[0] for s in S]); Z=[s[1][::-1] for s in S]         # left (sea) to right (shore)
def fold(z):
    x=z.real; c=np.argmax(z.imag); 
    dx=np.diff(x[c:]); neg=np.where(dx<0)[0]
    if len(neg)==0: 
        sl=-np.diff(z.imag[c:])/np.maximum(np.diff(x[c:]),1e-9); k=c+int(np.argmax(sl)); return c,k,k+1,False
    # the back of the tube: furthest back after the first fold; the tip: furthest forward before it
    first=c+neg[0]; hi=np.where(x[first:]>x[first]+1.0)[0]; hi=first+(hi[0] if len(hi) else len(x)-first)
    k=first+int(np.argmin(x[first:hi])); return c,c+int(np.argmax(x[c:k+1])),k,True
F=[fold(z) for z in Z]
iv=next(i for i,f in enumerate(F) if f[3]); tv=t[iv]; tt=tv+0.95*(t[-1]-tv)   # (the last moments: the jet's thin edge runs through the surface ahead)
Hb=Z[iv].imag.max(); touch=(tt-tv)/np.sqrt(Hb)
xv=Z[iv].real[F[iv][0]]; cv=np.polyfit(t[iv-15:iv+1],[Z[i].real[F[i][0]] for i in range(iv-15,iv+1)],1)[0]
print('vertical at',tv,'x',xv,'depth',1-xv/SL,'Hb',Hb,'Hb/hb',Hb/(1-xv/SL),'touch',touch,'crest speed/sqrt(gHb)',cv/np.sqrt(Hb))
def arc(z,n,power=1.0):
    s=np.concatenate([[0],np.cumsum(np.abs(np.diff(z)))]); u=np.linspace(0,1,n+1)[1:]**power*s[-1]
    return np.interp(u,s,z.real)+1j*np.interp(u,s,z.imag)
def frame(p):
    tq=tv+p*(tt-tv); i=int(np.clip(np.searchsorted(t,tq),1,len(t)-1))
    i=i if abs(t[i]-tq)<abs(t[i-1]-tq) else i-1
    z=Z[i]; c,tip,cave,_=fold(z)
    xr=z.real[c] if tq<=tv else xv+1.35*np.sqrt(Hb)*(tq-tv)
    H=Hb if tq>tv-1.0 else z.imag.max()
    w=(z-xr)/H
    # back: taper to the still level 5.5 heights behind
    m=(w.real>-5.5)&(np.arange(len(z))<=c); b=w[m]; b=b.real+1j*b.imag*(lambda q:q*q*(3-2*q))(np.clip((b.real+5.5)/4.2,0,1))**0.6
    xs=-5.5+(b[-1].real+5.5)*(1-(1-np.linspace(0,1,REAR))**1.7)
    rear=xs+1j*np.interp(xs,b.real,b.imag); rear[0]=rear[0].real
    top=arc(w[c:tip+1],TOP) if tip>c else np.repeat(w[c],TOP)
    under=arc(w[tip:cave+1],UNDER)
    f=w[cave:]; f=f[f.real<w[cave].real+3.2]; face=arc(f,FACE,1.35); face[-1]=face[-1].real+0j
    return np.concatenate([rear,top,under,face])
ps=[-4,-3,-2.2,-1.6,-1.1,-0.75,-0.5,-0.3,-0.15,0,0.12,0.25,0.38,0.5,0.62,0.74,0.86,0.94,1.0]
fr=[frame(p) for p in ps]
with open(OUT,'wb') as o:
    o.write(struct.pack('>iif',len(ps),REAR+TOP+UNDER+FACE,touch))
    for p,f in zip(ps,fr):
        o.write(struct.pack('>f',p))
        for q in f: o.write(struct.pack('>ff',q.real,q.imag))
