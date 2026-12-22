"""The four layers' liquid water, evened out (the share of a picture above 1 - c is c) and laid in one RGBA picture. See make.py."""
import numpy as np, sys, scipy.ndimage as nd
def even(f,n=384,sig=0.8,blend=3.0):
    a=np.load(f)['lwp'].astype(np.float32); m=a.shape[0]; a=nd.gaussian_filter(a,sig*m/384,mode='wrap')
    # (where there is no cloud, the nearness of cloud: a wider blur, so that the ranks go on smoothly)
    b=nd.gaussian_filter(a,blend*m/144,mode='wrap'); a=a+0.15*b+0.03*nd.gaussian_filter(a,2.5*blend*m/144,mode='wrap')
    c=(np.arange(n)+.5)*m/n-.5; a=nd.map_coordinates(a,np.meshgrid(c,c,indexing='ij'),order=3 if m<n else 1,mode='grid-wrap')
    r=np.empty(n*n); r[np.argsort(a.ravel())]=(np.arange(n*n)+.5)/(n*n); return (r.reshape(n,n)*255+.5).astype(np.uint8)
