"""
The clouds the shaders draw (src/client/resources/td_clouds), grown in a small large-eddy model.

    CLOUDS_WORK=/some/empty/folder python3 make.py [heaps|layers|atlas|cirrus|cells|pack ...]     (all by default)

Needs numpy, scipy and gcc; about 70 minutes on one core and under 1 GB. Set OMP_NUM_THREADS for more cores.

heaps   A moist Boussinesq model (les.c, les.py) of air rising from warm, wet patches of ground through a
        conditionally unstable layer under an inversion: advection by MacCormack's scheme, condensation by saturation
        adjustment, latent heat and the water's weight in the buoyancy, pressure by a spectral projection, a little
        vorticity confinement for the finest eddies. Entrainment, the thermals' cauliflower, the flat base, the
        shreds of an old cloud and a storm's anvil come out of it by themselves.
layers  The same model for a thin elevated layer cooled at its top (layer.py): closed cells, tufts and rolls.
atlas   Sixteen of the clouds as 96 x 96 x 80 tiles (bake.py), four by four; prints the height over radius of each, which
        td_weather.glsl holds in TD_HEAP_ASPECT.
cirrus  Four pictures of cirrus from below (cirrus.py): ice falls from cells near the top of its layer into slower air
        and trails behind, and the layer's turbulence draws the trails out: combed, hooked, dense, and fine threads.
cells   The layers' liquid water (cells.py) and the cirrus as one 800 x 400 picture: two squares of 384, each with a rim of
        8 of its own far side around it, so that it can be read smoothly and in coarser levels across its seam.
pack    Both as resources (pack.py; the mod reads them in CloudVolumes).
"""
import json, os, sys
WORK = os.environ.setdefault('CLOUDS_WORK', os.path.abspath('clouds_work'))
HERE = os.path.dirname(os.path.abspath(__file__))
os.makedirs(WORK, exist_ok=True); os.chdir(WORK); sys.path.insert(0, HERE)
import numpy as np

# (n cells across L metres and nz up from zb under the base; dt and T seconds; gam K/km up to zi, gami above; rh the air's
# humidity; srcs the warm patches: x, y, radius, strength; shear m/s per km)
HEAPS = {'hum1':dict(n=144,L=2400,nz=56,zb=-300.,dt=4,T=1500,snaps=(700,1000,1250,1500),zi=350,gami=12,gam=3.6,srcs=((-300,0,420,1.0),(300,150,350,.9),(50,-350,300,.8)),qexc=1.0,thexc=.3,rh=.75),
'hum2':dict(n=144,L=2600,nz=56,zb=-300.,dt=4,T=1600,snaps=(800,1100,1350,1600),zi=300,gami=12,gam=3.6,srcs=((-550,-100,330,.9),(0,100,400,1.0),(550,-50,330,.85)),qexc=1.0,thexc=.3,rh=.7,shear=2.5,seed=2),
'hum3':dict(n=144,L=2200,nz=60,zb=-300.,dt=4,T=1500,snaps=(700,950,1200,1500),off=1100,zi=450,gami=10,gam=3.6,srcs=((-200,-150,380,1.0),(250,250,380,.9)),qexc=1.0,thexc=.3,rh=.75,shear=1.5,seed=3),
'med1':dict(n=144,L=3000,nz=100,zb=-300.,dt=4,T=1500,snaps=(800,1000,1200,1500),zi=1000,gami=9,gam=3.5,srcs=((-250,0,600,1.0),(400,250,450,.8)),qexc=1.4,thexc=.4,rh=.8,shear=1.0),
'med2':dict(n=144,L=3200,nz=96,zb=-300.,dt=4,T=1600,snaps=(850,1050,1300,1600),zi=900,gami=9,gam=3.5,srcs=((-500,0,520,1.0),(300,-300,520,.9),(700,350,350,.8)),qexc=1.4,thexc=.4,rh=.85,shear=2.5,seed=5),
'med3':dict(n=144,L=3000,nz=100,zb=-300.,dt=4,T=1500,snaps=(800,1000,1200,1400),off=1000,zi=1200,gami=8,gam=3.4,srcs=((0,0,700,1.0),(-600,300,350,.8)),qexc=1.4,thexc=.4,rh=.8,shear=1.5,seed=6),
'dec1':dict(n=112,L=2200,nz=64,zb=-300.,dt=4,T=1300,snaps=(700,850,1000,1150,1300),off=480,zi=700,gami=8,gam=3.9,srcs=((-250,0,380,1.0),(300,150,330,.9)),qexc=.8,thexc=.3,rh=.5,shear=4.0,seed=7),
'con1':dict(n=144,L=6000,nz=144,zb=-400.,dt=5,T=2000,snaps=(1000,1300,1600,2000),zi=4000,gami=7,gam=3.2,srcs=((-500,0,1100,1.0),(900,500,900,.8)),qexc=1.8,thexc=.6,rh=.8,shear=.8,pulse=400),
'con2':dict(n=144,L=6400,nz=128,zb=-400.,dt=5,T=2100,snaps=(1100,1400,1700,2100),zi=3500,gami=7,gam=3.2,srcs=((-1100,-200,1000,.9),(500,300,1200,1.0),(1500,-600,700,.7)),qexc=1.8,thexc=.6,rh=.85,shear=1.6,pulse=420,seed=9),
'con3':dict(n=144,L=6000,nz=144,zb=-400.,dt=5,T=2000,snaps=(1000,1300,1600,1900),zi=4200,gami=7,gam=3.1,srcs=((0,0,1300,1.0),(-1300,700,600,.8),(1200,-300,600,.7)),qexc=2.0,thexc=.6,rh=.8,shear=.3,pulse=380,seed=10),
'cb1':dict(n=160,L=36000,nz=92,zb=-800.,dt=8,T=5400,snaps=(4000,4400,4800,5200),zi=9500,gami=18,gam=3.2,srcs=((-2000,0,4800,1.0),(3000,1500,3000,.7)),qexc=2.8,thexc=1.2,rh=.8,rhtop=.35,shear=1.2,pulse=1200,tail=False),
'cb2':dict(n=160,L=36000,nz=92,zb=-800.,dt=8,T=5400,snaps=(4000,4400,4800,5200),zi=9500,gami=18,gam=3.2,srcs=((-3500,-500,3600,.9),(1000,500,4200,1.0),(6000,0,2500,.6)),qexc=2.8,thexc=1.2,rh=.8,rhtop=.35,shear=1.0,pulse=1100,tail=False,seed=4)}
LAYERS = {'floc':dict(n=384,sat=.5,shear=6.,T=1010,snaps=(800,1000),seed=11),'perl':dict(n=384,sat=.3,shear=2.5,T=910,snaps=(700,900),seed=12),
'sc2':dict(n=192,sat=.2,shear=4.,T=1110,snaps=(900,1100),Q=2.5e-3,seed=13),'und':dict(n=384,sat=.35,shear=12.,T=910,snaps=(780,900),free=8.,Q=2e-3,seed=14)}
# (which cloud at which time, four each: humilis, mediocris, congestus; then two falling apart and two storms)
TILES = ['hum1_700', 'hum2_800', 'hum2_1100', 'hum3_700', 'med2_852', 'med3_800', 'med1_1000', 'med2_1052',
         'con1_1300', 'con2_1100', 'con3_1300', 'con1_1600', 'dec1_1000', 'hum2_1352', 'cb1_4400', 'cb2_4800']
CELLS = ['floc_1002', 'perl_702', 'sc2_1104', 'und_780']


def heaps():
    import les
    for name, kw in HEAPS.items(): les.run(name, **kw)


def layers():
    import layer
    for name, kw in LAYERS.items(): layer.run(name, **kw)


def atlas():
    import bake
    a = np.zeros((bake.NZ, 4 * 96, 4 * 96, 4), np.uint8)
    asp = []
    for k, t in enumerate(TILES):
        t, r = bake.tile(f'q_{t}.npz')
        asp.append(round(float(r), 3))
        a[:, k // 4 * 96:(k // 4 + 1) * 96, k % 4 * 96:(k % 4 + 1) * 96] = t
    # (fewer levels where they do not show: the file is a quarter smaller)
    for c, s in ((1, 4), (2, 8), (3, 4)): a[..., c] = np.minimum((a[..., c].astype(int) + s // 2) // s * s, 255)
    a.tofile('heaps.raw')
    print('TD_HEAP_ASPECT', asp)


def cirrus():
    import cirrus
    for k in range(4): np.save(f'ci{k}.npy', cirrus.make(k))


def cells():
    import cells
    rim = lambda a: np.pad(a, ((8, 8), (8, 8), (0, 0)), mode='wrap')
    low = np.stack([cells.even(f'L_{t}.npz') for t in CELLS], -1)
    high = (np.clip(np.stack([np.load(f'ci{k}.npy') for k in range(4)], -1), 0, 1) * 255 + .5).astype(np.uint8)
    np.concatenate([rim(low), rim(high)], 1).tofile('cells.raw')


def pack():
    import subprocess
    out = os.path.join(HERE, '../../src/client/resources/td_clouds')
    for f, w, h, d in (('heaps', 384, 384, 80), ('cells', 800, 400, 1)):
        subprocess.check_call([sys.executable, os.path.join(HERE, 'pack.py'), f + '.raw', str(w), str(h), str(d), os.path.join(out, f + '.tdcv')])


for step in sys.argv[1:] or ['heaps', 'layers', 'atlas', 'cirrus', 'cells', 'pack']: globals()[step]()
