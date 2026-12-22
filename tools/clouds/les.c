// Moist Boussinesq large-eddy model of single cumulus clouds: MacCormack semi-Lagrangian advection, saturation
// adjustment, buoyancy, vorticity confinement. (The pressure projection is spectral, in les.py.)
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <omp.h>
#define IDX(i,j,k) ((size_t)(k)*nx*ny+(size_t)(j)*nx+(i))
static inline int wrp(int i,int n){ i%=n; return i<0?i+n:i; }
// trilinear at grid position; x,y periodic, z clamped. returns min/max of corners too
static inline float tri(const float*f,int nx,int ny,int nz,float x,float y,float z,float*lo,float*hi){
  float fx=floorf(x),fy=floorf(y); if(z<0)z=0; if(z>nz-1.001f)z=nz-1.001f; float fz=floorf(z);
  int i=wrp((int)fx,nx),j=wrp((int)fy,ny),k=(int)fz,i1=i+1==nx?0:i+1,j1=j+1==ny?0:j+1; x-=fx;y-=fy;z-=fz;
  const float*p=f+(size_t)k*nx*ny,*q=p+(size_t)nx*ny; size_t a=(size_t)j*nx,b=(size_t)j1*nx;
  float c0=p[a+i],c1=p[a+i1],c2=p[b+i],c3=p[b+i1],c4=q[a+i],c5=q[a+i1],c6=q[b+i],c7=q[b+i1];
  if(lo){ *lo=fminf(fminf(fminf(c0,c1),fminf(c2,c3)),fminf(fminf(c4,c5),fminf(c6,c7)));
          *hi=fmaxf(fmaxf(fmaxf(c0,c1),fmaxf(c2,c3)),fmaxf(fmaxf(c4,c5),fmaxf(c6,c7))); }
  float a0=c0+x*(c1-c0),a1=c2+x*(c3-c2),a2=c4+x*(c5-c4),a3=c6+x*(c7-c6); float b0=a0+y*(a1-a0),b1=a2+y*(a3-a2);
  return b0+z*(b1-b0);
}
// advect nf fields by (u,v,w) (cells per step already scaled by s = dt/dx)
void advect(int nx,int ny,int nz,int nf,float**F,float**G,const float*u,const float*v,const float*w,float s){
  size_t N=(size_t)nx*ny*nz; float**T=malloc(nf*sizeof(float*)); for(int f=0;f<nf;f++)T[f]=malloc(N*4);
  #pragma omp parallel for schedule(static)
  for(int k=0;k<nz;k++)for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){ size_t c=IDX(i,j,k);
    float x=i-s*u[c],y=j-s*v[c],z=k-s*w[c];
    // (midpoint)
    float xm=i-0.5f*s*u[c],ym=j-0.5f*s*v[c],zm=k-0.5f*s*w[c];
    x=i-s*tri(u,nx,ny,nz,xm,ym,zm,0,0);y=j-s*tri(v,nx,ny,nz,xm,ym,zm,0,0);z=k-s*tri(w,nx,ny,nz,xm,ym,zm,0,0);
    for(int f=0;f<nf;f++)T[f][c]=tri(F[f],nx,ny,nz,x,y,z,0,0); }
  #pragma omp parallel for schedule(static)
  for(int k=0;k<nz;k++)for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){ size_t c=IDX(i,j,k);
    float xm=i-0.5f*s*u[c],ym=j-0.5f*s*v[c],zm=k-0.5f*s*w[c];
    float um=tri(u,nx,ny,nz,xm,ym,zm,0,0),vm=tri(v,nx,ny,nz,xm,ym,zm,0,0),wm=tri(w,nx,ny,nz,xm,ym,zm,0,0);
    float x=i-s*um,y=j-s*vm,z=k-s*wm, X=i+s*u[c],Y=j+s*v[c],Z=k+s*w[c];
    for(int f=0;f<nf;f++){ float lo,hi; tri(F[f],nx,ny,nz,x,y,z,&lo,&hi); float back=tri(T[f],nx,ny,nz,X,Y,Z,0,0);
      float r=T[f][c]+0.5f*(F[f][c]-back); G[f][c]=r<lo||r>hi?T[f][c]:r; } }
  for(int f=0;f<nf;f++)free(T[f]); free(T);
}
// saturation adjustment and buoyancy; ql out; w += dt b
void moist(int nx,int ny,int nz,const float*th,const float*qt,float*ql,float*w,const float*th0,const float*qv0,
           const float*exn,const float*pres,float dt){
  const float L=2.5e6f,cp=1004.f,g=9.81f;
  #pragma omp parallel for schedule(static)
  for(int k=0;k<nz;k++){ float pi=exn[k],p=pres[k];
    for(size_t c=IDX(0,0,k);c<IDX(0,0,k+1);c++){ float T=th[c]*pi; float es=611.2f*expf(17.67f*(T-273.15f)/(T-29.65f)); float qs=0.622f*es/(p-0.378f*es);
      float q=0; if(qt[c]>qs){ float dq=qs*17.67f*243.5f/((T-29.65f)*(T-29.65f)); q=(qt[c]-qs)/(1+L/cp*dq);
        T+=L/cp*q; es=611.2f*expf(17.67f*(T-273.15f)/(T-29.65f)); qs=0.622f*es/(p-0.378f*es); dq=qs*17.67f*243.5f/((T-29.65f)*(T-29.65f));
        q+=(qt[c]-q-qs)/(1+L/cp*dq); if(q<0)q=0; }
      ql[c]=q; float the=th[c]+L/cp/pi*q; float b=g*((the-th0[k])/th0[k]+0.61f*(qt[c]-q-qv0[k])-q); w[c]+=dt*b; } }
}
// vorticity confinement
void confine(int nx,int ny,int nz,float*u,float*v,float*w,float dx,float dt,float eps){
  size_t N=(size_t)nx*ny*nz; float*ox=malloc(N*4),*oy=malloc(N*4),*oz=malloc(N*4),*m=malloc(N*4); float h=0.5f/dx;
  #pragma omp parallel for
  for(int k=0;k<nz;k++)for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){ size_t c=IDX(i,j,k); int ip=i+1==nx?0:i+1,im=i?i-1:nx-1,jp=j+1==ny?0:j+1,jm=j?j-1:ny-1,kp=k+1<nz?k+1:k,km=k?k-1:k;
    #define D(f,a,b) ((f[a]-f[b])*h)
    size_t xp=IDX(ip,j,k),xm=IDX(im,j,k),yp=IDX(i,jp,k),ym=IDX(i,jm,k),zp=IDX(i,j,kp),zm=IDX(i,j,km);
    ox[c]=D(w,yp,ym)-D(v,zp,zm); oy[c]=D(u,zp,zm)-D(w,xp,xm); oz[c]=D(v,xp,xm)-D(u,yp,ym); m[c]=sqrtf(ox[c]*ox[c]+oy[c]*oy[c]+oz[c]*oz[c]); }
  #pragma omp parallel for
  for(int k=1;k<nz-1;k++)for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){ size_t c=IDX(i,j,k); int ip=i+1==nx?0:i+1,im=i?i-1:nx-1,jp=j+1==ny?0:j+1,jm=j?j-1:ny-1;
    float gx=D(m,IDX(ip,j,k),IDX(im,j,k)),gy=D(m,IDX(i,jp,k),IDX(i,jm,k)),gz=D(m,IDX(i,j,k+1),IDX(i,j,k-1)); float l=sqrtf(gx*gx+gy*gy+gz*gz)+1e-6f; gx/=l;gy/=l;gz/=l;
    float s=dt*eps*dx; u[c]+=s*(gy*oz[c]-gz*oy[c]); v[c]+=s*(gz*ox[c]-gx*oz[c]); w[c]+=s*(gx*oy[c]-gy*ox[c]); }
  free(ox);free(oy);free(oz);free(m);
}
// spectral projection of half-spectra (complex interleaved), kx nx/2+1 fastest
void project(int nx,int ny,int nz,float*U,float*V,float*W){
  int mx=nx/2+1;
  #pragma omp parallel for
  for(int k=0;k<nz;k++){ float kz=(k<=nz/2?k:k-nz)/(float)nz; for(int j=0;j<ny;j++){ float ky=(j<=ny/2?j:j-ny)/(float)ny; for(int i=0;i<mx;i++){ float kx=i/(float)nx;
    // (modified wavenumbers: centred differences would leave checkerboards; exact spectral)
    float k2=kx*kx+ky*ky+kz*kz; if(k2<=0)continue; size_t c=2*((size_t)k*ny*mx+(size_t)j*mx+i);
    float k4=16*k2*k2,f=expf(-0.7f*k4*k4); for(int r=0;r<2;r++){ float d=(kx*U[c+r]+ky*V[c+r]+kz*W[c+r])/k2; U[c+r]=f*(U[c+r]-kx*d); V[c+r]=f*(V[c+r]-ky*d); W[c+r]=f*(W[c+r]-kz*d); } } } }
}
// quick side-view preview: orthographic along +y (or -y), sun dir (sx,sy,sz), density field d (extinction per cell)
void preview(int nx,int ny,int nz,const float*d,float*img,float*alp,float sx,float sy,float sz){
  size_t N=(size_t)nx*ny*nz; float*od=malloc(N*4);
  #pragma omp parallel for schedule(dynamic)
  for(int k=0;k<nz;k++)for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){ size_t c=IDX(i,j,k); if(d[c]<=0){od[c]=0;continue;} float t=0; for(int s=1;s<160;s++){ float x=i+sx*s,y=j+sy*s,z=k+sz*s; if(x<0||y<0||z<0||x>nx-2||y>ny-2||z>nz-2)break; t+=tri(d,nx,ny,nz,x,y,z,0,0); if(t>40)break; } od[c]=t; }
  #pragma omp parallel for
  for(int k=0;k<nz;k++)for(int i=0;i<nx;i++){ float T=1,L=0; for(int j=0;j<ny;j++){ size_t c=IDX(i,j,k); if(d[c]<=0)continue; float a=1-expf(-d[c]); float s=0.75f*expf(-od[c]*1.2f)+0.5f/(1+0.12f*od[c])*(1-expf(-od[c]))+0.22f*(0.6f+0.4f*k/(float)nz); L+=T*a*s; T*=1-a; if(T<0.01f)break; } img[k*nx+i]=L; alp[k*nx+i]=1-T; }
  free(od);
}
// sky visibility: mean over ndir directions of exp(-k * depth) (d: 0..1 density; k per cell), and the depth of cloud overhead (cells)
void skyvis(int nx,int ny,int nz,const float*d,float*vis,float*up,float k,int ndir,const float*dirs){
  #pragma omp parallel for schedule(dynamic)
  for(int z=0;z<nz;z++)for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){ size_t c=IDX(i,j,z); float s=0;
    for(int q=0;q<ndir;q++){ float dx=dirs[3*q],dy=dirs[3*q+1],dz=dirs[3*q+2],t=0,st=1.5f,a=1.0f; while(a<150){ float x=i+dx*a,y=j+dy*a,h=z+dz*a; if(x<0||y<0||h<0||x>nx-2||y>ny-2||h>nz-2)break; t+=st*tri(d,nx,ny,nz,x,y,h,0,0); if(t*k>5)break; a+=st; st*=1.08f; } s+=expf(-k*t); }
    vis[c]=s/ndir; }
  for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){ float a=0; for(int z=nz-1;z>=0;z--){ size_t c=IDX(i,j,z); a+=d[c]; up[c]=a; } }
}
