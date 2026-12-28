import math
from shapely.geometry import Polygon, LineString
PHI=(1+5**0.5)/2
H=36.0                     # cap height (generous negative space: ~50% of the 72-unit visible icon)
W=H/PHI*1.08               # near-golden width; a hair wider so the counters stay open at 48px
CX,CY=54.0,53.5            # optical centre, a touch above the geometric one
L=CX-W/2; R=CX+W/2; T=CY-H/2; B=CY+H/2
S=2.9                      # hairline stems
DT=7.4                     # bold diagonal (perpendicular thickness): high stroke contrast
OV=1.5                     # pointed vertices overshoot cap line and baseline
def solve_theta():
    dx=R-L; dy=(B+OV)-(T-OV)
    lo,hi=math.atan2(dy,dx)-0.6,math.atan2(dy,dx)
    for _ in range(100):
        th=(lo+hi)/2
        d=abs(dx*math.sin(th)-dy*math.cos(th))
        if d>DT: lo=th
        else: hi=th
    return (lo+hi)/2
TH=solve_theta(); V=(math.cos(TH),math.sin(TH))
A1=(L,T-OV); A2=(R,B+OV)               # pointed vertices
def on_x(p,x): t=(x-p[0])/V[0]; return (x,p[1]+t*V[1])
Q1=on_x(A1,R-S)        # upper edge meets right stem (inner)
Q2=on_x(A2,L+S)        # lower edge meets left stem (inner)
def lerp(a,b,t): return (a[0]+(b[0]-a[0])*t,a[1]+(b[1]-a[1])*t)
def trap(prev,q,nxt,depth=0.45,span=1.5):
    # shallow ink trap: soften the acute inner joint (keeps small sizes from clogging)
    a=lerp(q,prev,span/math.dist(q,prev)); b=lerp(q,nxt,span/math.dist(q,nxt))
    m=((a[0]+b[0])/2,(a[1]+b[1])/2); dirx,diry=q[0]-m[0],q[1]-m[1]; n=math.hypot(dirx,diry)
    tip=(q[0]-dirx/n*(-depth),q[1]-diry/n*(-depth)) if False else (q[0]+dirx/n*depth,q[1]+diry/n*depth)
    return [a,tip,b]
# signature: a tiny facet that cuts the tip of the first stem's top-left vertex
F=0.9
cut_a=(L,T-OV+F*1.9); cut_b=lerp(A1,on_x(A1,L+3),F/math.dist(A1,on_x(A1,L+3)))
pts=[(L,B),cut_a,cut_b]
pts+=trap(cut_b,Q1,(R-S,T))
pts+=[(R-S,T),(R,T),A2]
pts+=trap(A2,Q2,(L+S,B))
pts+=[(L+S,B)]
N=Polygon(pts).buffer(0)
def path_of(poly):
    c=list(poly.exterior.coords)[:-1]
    return 'M'+' L'.join(f'{x:.2f},{y:.2f}' for x,y in c)+' Z'
NPATH=path_of(N)
# accents
EDGE=(lerp(cut_b,Q1,0.10),lerp(cut_b,Q1,0.93))                      # hairline on the diagonal's upper edge
nx,ny=-V[1],V[0]
c0=(A1[0]+nx*DT/2,A1[1]+ny*DT/2); c1=(A2[0]-nx*DT/2,A2[1]-ny*DT/2)
mid=LineString([lerp(c0,c1,-1),lerp(c0,c1,2)]).intersection(N.buffer(-1.2))
CENTER=(tuple(mid.coords[0]),tuple(mid.coords[-1]))
