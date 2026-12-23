package com.github.xandergos.terraindiffusionmc.lem;
/** Self-checking test of the landscape-evolution kernel (run its main): determinism, incision, sediment laid down only where
 * it can lie and never more than was cut above it, steep slopes kept. */

import com.github.xandergos.terraindiffusionmc.lem.LandscapeEvolution.*;
import java.util.*;
public class LandscapeEvolutionCheck {
  static int fails=0; static void ok(boolean b,String m){ System.out.println((b?"PASS ":"FAIL ")+m); if(!b)fails++; }
  public static void main(String[] a){
    int N=256; float[] z=new float[N*N]; Random r=new Random(7);
    for(int i=0;i<N;i++)for(int j=0;j<N;j++){ double v=600-1.5*i + 40*Math.sin(j*0.05)*Math.cos(i*0.03) + 3*r.nextGaussian();
      if(j>180) v+= (j-180)*25.0; // cliffs: ~40 deg slope band
      z[i*N+j]=(float)v; }
    Input in=new Input(); in.w=N; in.h=N; in.z=z; in.runoffConst=0.4f; Params p=new Params(); p.seed=1;
    long t=System.nanoTime(); Result A=LandscapeEvolution.evolve(in,p); double ms=(System.nanoTime()-t)/1e6;
    Result B=LandscapeEvolution.evolve(in,p);
    ok(Arrays.equals(A.delta,B.delta),"deterministic");
    double maxDn=0; int ch=0; for(float d:A.delta){maxDn=Math.min(maxDn,d); if(d<-0.5)ch++;}
    ok(maxDn<-1,"incises (max cut "+maxDn+" m, "+ch+" px changed >0.5 m, "+A.channelPixels+" channel px)");
    p.deposition=0; double up=0; for(float d:LandscapeEvolution.evolve(in,p).delta) up=Math.max(up,d); p.deposition=new Params().deposition;
    ok(up<LEVEL,"without sediment no raises ("+up+" m)");
    sediment("this ground",z,N,A.delta,in);
    float[] f=front(N); Input g=new Input(); g.w=N; g.h=N; g.z=f; g.runoffConst=0.4f; sediment("mountain front",f,N,LandscapeEvolution.evolve(g,p).delta,g);
    for(int i=150;i<N;i++)for(int j=0;j<N;j++) f[i*N+j]=(float)(60-30*Math.sin(Math.PI*Math.min(1,(i-150)/40.0))*Math.min(1,Math.min(j,N-1-j)/20.0)); // a lake 30 m deep instead, too deep to be breached
    sediment("lake below the front",f,N,LandscapeEvolution.evolve(g,p).delta,g);
    int s45b=0,s45a=0,s30b=0,s30a=0;
    for(int i=1;i<N-1;i++)for(int j=1;j<N-1;j++){ int k=i*N+j;
      double gb=Math.hypot(z[k+1]-z[k-1],z[k+N]-z[k-N])/60, ga=Math.hypot(z[k+1]+A.delta[k+1]-z[k-1]-A.delta[k-1],z[k+N]+A.delta[k+N]-z[k-N]-A.delta[k-N])/60;
      if(gb>1)s45b++; if(ga>1)s45a++; if(gb>0.577)s30b++; if(ga>0.577)s30a++; }
    ok(s45a>=0.95*s45b,"steep slopes kept: >45deg "+s45b+" -> "+s45a+", >30deg "+s30b+" -> "+s30a);
    System.out.printf("time %.0f ms for %dx%d%n",ms,N,N);
    System.exit(fails==0?0:1);
  }
  /** What creep and thin river deposits may raise anywhere, m. */
  static final double LEVEL=0.5;
  /** Valleys in a steep range, then a plain that falls 6 m per km, with 2 m of noise: hollows and ground for a fan. */
  static float[] front(int N){ float[] z=new float[N*N]; Random r=new Random(3); for(int i=0;i<N;i++)for(int j=0;j<N;j++){ double y=Math.max(0,150-i);
      z[i*N+j]=(float)(60-0.18*Math.max(0,i-150)+6*y+Math.min(1,y/30)*60*Math.abs(Math.sin(j*Math.PI/64))+2*r.nextGaussian()); } return z; }
  /** Sediment fills hollows up to their brim; above that it lies only on gentle ground (a fan, a valley floor), never as a new top.
   * The fall is measured down to the water, since the front of a delta is steep below it. */
  static void sediment(String name,float[] z,int N,float[] d,Input in){
    double[] brim=brim(z,N); int hollow=0,fan=0,wrong=0; double most=0,over=0;
    for(int i=1;i<N-1;i++)for(int j=1;j<N-1;j++){ int k=i*N+j; most=Math.max(most,d[k]); if(d[k]<=LEVEL) continue; double o=z[k]+d[k]-brim[k]; over=Math.max(over,o); if(o<=LEVEL){ hollow++; continue; }
      double fall=0,hi=-1e9; for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++) if(x!=0||y!=0){ int q=k+y*N+x; double h=z[q]+d[q]; hi=Math.max(hi,h); fall=Math.max(fall,(z[k]+d[k]-Math.max(h,brim[q]))/(30*Math.hypot(x,y))); }
      if(fall<0.05&&z[k]+d[k]<=hi) fan++; else wrong++; }
    ok(hollow+fan>0&&wrong==0,"sediment lies where it can, "+name+": raised over "+LEVEL+" m "+hollow+" px in hollows, "+fan+" on gentle ground, "+wrong+" elsewhere (most "+most+" m, over the brim "+over+" m)");
    // The rivers alone, without creep, blur and fade, which move ground too: sediment only goes down.
    Params p=new Params(); p.seed=1; p.hillslopes=0; p.detailRestore=0; p.band=1<<20; float[] e=LandscapeEvolution.evolve(in,p).delta;
    Integer[] o=new Integer[N*N]; for(int k=0;k<o.length;k++) o[k]=k; Arrays.sort(o,(x,y)->Double.compare(brim[y],brim[x]));
    double sum=0,worst=-1e9,laid=0,cut=0; for(int k:o){ sum+=e[k]; worst=Math.max(worst,sum); if(e[k]>0) laid+=e[k]; else cut-=e[k]; }
    ok(laid>0&&worst<=0.01,"above any level no more laid down than cut, "+name+" ("+laid+" of "+cut+" m px, worst level "+worst+")");
  }
  /** Height at which water would run off each pixel towards the edge of the window. */
  static double[] brim(float[] z,int N){ double[] f=new double[N*N]; boolean[] s=new boolean[N*N]; PriorityQueue<double[]> q=new PriorityQueue<>((x,y)->Double.compare(x[0],y[0]));
    for(int k=0;k<N*N;k++) if(k/N==0||k%N==0||k/N==N-1||k%N==N-1){ f[k]=z[k]; s[k]=true; q.add(new double[]{f[k],k}); }
    while(!q.isEmpty()){ int c=(int)q.poll()[1]; for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){ int i=c/N+y,j=c%N+x; if(i<0||j<0||i>=N||j>=N||s[i*N+j]) continue; int b=i*N+j; s[b]=true; f[b]=Math.max(z[b],f[c]); q.add(new double[]{f[b],b}); } }
    return f; }
}
