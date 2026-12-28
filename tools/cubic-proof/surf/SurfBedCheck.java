package com.github.xandergos.terraindiffusionmc.client.surf;
import java.util.*;
/** Where waves break on the bed of a metre world's sea: a straight shore, the depths by distance measured on the terrain model's coasts, without and with the curve. Limit set before the run: a breaker's height over the depth of the water under it (blocks as the game lays them, mean of 13) 0.55 to 1.15. */
public final class SurfBedCheck {
  static final double[] X={0,15,45,75,105,135,165,195,255,315,405}, ALL={0,.05,.18,.37,.66,.99,1.36,1.82,2.45,3.27,5.33}, PLANET={0,.02,.08,.14,.20,.29,.39,.59,.71,1.23,1.55};
  static double at(double[] t,double x){ for(int i=1;i<X.length;i++) if(x<=X[i]) return t[i-1]+(t[i]-t[i-1])*(x-X[i-1])/(X[i]-X[i-1]); return t[t.length-1]; }
  static final java.lang.reflect.Method DEPTH; static { try { DEPTH=Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.SeaBed").getDeclaredMethod("depth",float.class); DEPTH.setAccessible(true); } catch(ReflectiveOperationException e){ throw new ExceptionInInitializerError(e); } }
  /** The mod's own curve, not a copy of it. */
  static double f(double d){ try { return (Float)DEPTH.invoke(null,(float)d); } catch(ReflectiveOperationException e){ throw new IllegalStateException(e); } }
  /** The bed itself, limit given before it was tried on the curve: at 45, 75 and 135 m from the shore between half and twice 0.1 x^(2/3) m deep. */
  static boolean bed(String name,java.util.function.DoubleUnaryOperator d){ boolean ok=true; StringBuilder b=new StringBuilder(); for(double x:new double[]{45,75,135}){ double want=0.1*Math.pow(x,2/3.0), r=d.applyAsDouble(x)/want; ok&=r>=0.5&&r<=2; b.append(String.format(Locale.ROOT," %.0f m: %.2f of %.2f m (%.2f)",x,d.applyAsDouble(x),want,r)); }
    System.out.println("BED "+name+(ok?" holds:":" does not hold:")+b); return ok; }
  public static void main(String[] a){ int bad=0,seen=0; int N=SurfField.N;
    if(!bed("middle of 14 coasts with the curve",x->f(at(ALL,x)))) bad++;
    if(bed("the model's own bed (must not hold)",x->at(ALL,x))) bad++;
    if(bed("three times the curve (must not hold)",x->3*f(at(ALL,x)))) bad++;
    bed("only the planets' coasts with the curve (for information)",x->f(at(PLANET,x)));
    for(int kind=0;kind<4;kind++){ double[] t=kind%2==0?ALL:PLANET; boolean curve=kind>=2; int out=0,in=0;
      System.out.println((kind%2==0?"middle of 14 coasts":"middle of the planets' coasts")+(curve?", with the curve":", as the model has it"));
      for(double hs:new double[]{0.5,1,1.5,2,2.5,3.5}){ double tp=5+2*hs; float[] g=new float[N*N]; int shore=200;
        for(int j=0;j<N;j++)for(int i=0;i<N;i++){ double d=shore-(i+.5), m=d>0?at(t,d):0; g[j*N+i]=(float)(Math.floor(d>0?-Math.max(curve?f(m):m,1e-3):Math.min(3,-d/10))+0.111); }
        SurfField s=new SurfField(0,0,g,new SurfField.Sea(hs,tp,0,6,9.81,Double.parseDouble(System.getProperty("feel","1"))),null,0.8,shore,N/2.0,100);
        List<double[]> r=new ArrayList<>();
        for(var chain:s.chains) for(var q:chain){ if(Math.abs(q.z[q.shore]-N/2.0)>40||q.edge<0.99) continue; int k=0; while(k<q.shore&&q.load[k]*hs<1) k++; double x=shore-q.x[k], m=at(t,Math.max(0,x)), bed=0; for(int e=-6;e<=6;e++) bed+=Math.max(0,-g[(N/2)*N+Math.max(0,Math.min(N-1,(int)Math.floor(q.x[k])+e))])/13; r.add(new double[]{x,q.gain[k]*hs,q.depth[k],bed,q.gain[k]*hs/bed,k}); }
        if(r.isEmpty()){ System.out.println("  no surf at all for waves of "+hs); if(curve) bad++; continue; }
        r.sort(Comparator.comparingDouble(z->z[4])); double[] m=r.get(r.size()/2), lo=r.get(r.size()/10), hi=r.get(r.size()*9/10); boolean edge=m[5]==0; boolean ok=edge||lo[4]>=0.55&&hi[4]<=1.15; if(!edge){ in++; seen++; } else out++;
        System.out.printf(Locale.ROOT,"  %s waves of %.1f m at sea, %4.1f s: break %3.0f m from the shore%s, %.2f m high, the waves feel %.2f m, the bed lies at %.2f m; height over true depth %.2f (nine of ten paths %.2f to %.2f)%n",ok?"ok  ":"FAIL",hs,tp,m[0],edge?" or farther out (edge of the surf's window)":"",m[1],m[2],m[3],m[4],lo[4],hi[4]);
        if(!ok) bad++;  }
    }
    if(seen==0) bad++; System.out.println(bad==0?"PASS":bad+" FAILED"); System.exit(bad==0?0:1); }
}
