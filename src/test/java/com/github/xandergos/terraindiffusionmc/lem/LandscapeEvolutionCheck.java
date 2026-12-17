package com.github.xandergos.terraindiffusionmc.lem;
/** Self-checking test of the landscape-evolution kernel (run its main): determinism, incision, steep slopes kept. */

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
    double maxUp=0, maxDn=0; int ch=0; for(float d:A.delta){maxUp=Math.max(maxUp,d); maxDn=Math.min(maxDn,d); if(d<-0.5)ch++;}
    ok(maxDn<-1,"incises (max cut "+maxDn+" m, "+ch+" px changed >0.5 m, "+A.channelPixels+" channel px)");
    ok(maxUp<0.5,"no big raises ("+maxUp+")");
    int s45b=0,s45a=0,s30b=0,s30a=0;
    for(int i=1;i<N-1;i++)for(int j=1;j<N-1;j++){ int k=i*N+j;
      double gb=Math.hypot(z[k+1]-z[k-1],z[k+N]-z[k-N])/60, ga=Math.hypot(z[k+1]+A.delta[k+1]-z[k-1]-A.delta[k-1],z[k+N]+A.delta[k+N]-z[k-N]-A.delta[k-N])/60;
      if(gb>1)s45b++; if(ga>1)s45a++; if(gb>0.577)s30b++; if(ga>0.577)s30a++; }
    ok(s45a>=0.95*s45b,"steep slopes kept: >45deg "+s45b+" -> "+s45a+", >30deg "+s30b+" -> "+s30a);
    System.out.printf("time %.0f ms for %dx%d%n",ms,N,N);
    System.exit(fails==0?0:1);
  }
}
