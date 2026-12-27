"""A new embedding of the unlabeled board. No source points survive extraction."""

import json
from collections import defaultdict

import numpy as np
from scipy.optimize import minimize
from shapely import LineString, Point, Polygon, box, coverage_is_valid, maximum_inscribed_circle

from shapely.ops import nearest_points

W, H = 4512, 2520
FRAME = box(0, 0, W, H)
SEED = 20261220


def cycle(edges, start=None):
    adj = defaultdict(list)
    for a, b in edges:
        adj[a].append(b)
        adj[b].append(a)
    assert all(len(ns) == 2 for ns in adj.values())
    a = min(adj) if start is None else start
    out = [a]
    last = a
    a = adj[a][0]
    while a != out[0]:
        out.append(a)
        last, a = a, next(t for t in adj[a] if t != last)
    assert len(out) == len(adj)
    return out


def structure(graph):
    rows = defaultdict(list)
    for a, b, faces in graph["edges"]:
        for face in faces:
            rows[face].append((a, b))
    faces = {face: cycle(ed) for face, ed in sorted(rows.items())}
    rim_edges = {(min(a,b), max(a,b)): keys[0] for a,b,keys in graph["edges"] if len(keys)==1}
    rim = cycle(rim_edges)
    degree = defaultdict(int)
    for a, b, _ in graph["edges"]:
        degree[a] += 1
        degree[b] += 1
    start = next(i for i,node in enumerate(rim) if degree[node] == 2)
    rim = rim[start:] + rim[:start]
    stops = [i for i,node in enumerate(rim) if degree[node] == 2] + [len(rim)]
    assert len(stops) == 5
    sides = [(rim + rim[:1])[a:b+1] for a,b in zip(stops,stops[1:])]
    risk = lambda side: sum(graph["provinces"][rim_edges[tuple(sorted(v))]]["water"]
                            for v in zip(side,side[1:]))
    ocean = max(range(4), key=lambda i: risk(sides[i]))
    # The side with the most open-water neighbours becomes the new east edge.
    # Choose the longer of the adjoining sides for the north.
    if len(sides[(ocean-1)%4]) < len(sides[(ocean+1)%4]):
        sides = [side[::-1] for side in reversed(sides)]
        ocean = max(range(4), key=lambda i: risk(sides[i]))
    sides = sides[(ocean-1)%4:] + sides[:(ocean-1)%4]
    return faces, sides, rim_edges


def embed(graph):
    faces, sides, rim_edges = structure(graph)
    n = graph["node_count"]
    keys = list(faces)
    nodes = np.zeros((n+len(keys), 2))
    fixed = np.zeros(len(nodes), bool)
    corners = np.array([[0.,0.], [W/H,0.], [W/H,1.], [0.,1.], [0.,0.]])
    rng = np.random.default_rng(SEED)
    for corner, side in enumerate(sides):
        # Fresh distances around the rim. Sea faces have long stretches of shelf.
        weights = [((1.33 if graph["provinces"][rim_edges[tuple(sorted(e))]]["water"] else 1.0)
                    * rng.uniform(.83,1.17)) for e in zip(side,side[1:])]
        t = np.r_[0., np.cumsum(weights)] / sum(weights)
        nodes[side] = corners[corner] + t[:,None]*(corners[corner+1]-corners[corner])
        fixed[side] = True

    tris, labels = [], []
    links = [row[:2] for row in graph["edges"]]
    for i,key in enumerate(keys):
        rim = faces[key]
        for a,b in zip(rim, rim[1:]+rim[:1]):
            tris.append([a,b,n+i])
            labels.append(i)
        links.extend((a,n+i) for a in rim)
    tris, labels, links = map(np.asarray, (tris,labels,links))
    lap = np.zeros((len(nodes),len(nodes)))
    for a,b in links:
        lap[a,a]+=1
        lap[b,b]+=1
        lap[a,b]-=1
        lap[b,a]-=1
    nodes[~fixed] = np.linalg.solve(lap[~fixed][:,~fixed], -lap[~fixed][:,fixed] @ nodes[fixed])
    a,b,c = tris.T
    u,v = nodes[b]-nodes[a], nodes[c]-nodes[a]
    face_sign = np.sign(u[:,0]*v[:,1]-u[:,1]*v[:,0])
    orientation = np.where(face_sign > 0,1.,-1.)
    assert all(len(set(orientation[labels == i]))==1 for i in range(len(keys)))
    goal = np.array([(2.25 if graph["provinces"][k]["water"] else
                      1.08 if graph["provinces"][k]["centre"] else .93) *
                     rng.uniform(.83,1.17) for k in keys])
    goal *= (W/H)/goal.sum()
    small = goal[labels] / np.bincount(labels)[labels]
    li, lj = links.T
    expected_link = np.zeros(len(links))
    expected_link[:len(graph["edges"])] = .17
    expected_link[len(graph["edges"]):] = .115

    def energy(position):
        v = nodes.copy()
        v[~fixed] = position.reshape(-1,2)
        va,vb,vc = v[a],v[b],v[c]
        x = vb-va
        y = vc-va
        at = ((x[:,0]*y[:,1]-x[:,1]*y[:,0])*.5)*orientation
        total = np.bincount(labels,at,minlength=len(keys))
        log = np.log(np.maximum(total/goal,.015))
        da = 2*log[labels]/np.maximum(total[labels],goal[labels]*.015)
        # Prevent slim and flipped triangles in the optimization. Only original
        # perimeter junctions are fixed. The face centres are auxiliary nodes.
        ratio = at/small
        ratio_safe = np.maximum(ratio,.04)
        lt = np.log(ratio_safe)
        bad = np.minimum(ratio-.04,0.)
        da += .12*(np.where(ratio>=.04,2*lt/ratio_safe,0.) + 480*bad)/small
        face_energy = (log**2).sum() + .12*((lt**2).sum() + 240*(bad**2).sum())
        edge_len = np.linalg.norm(x,axis=1).clip(.004)
        altitude = 2*at/edge_len
        margin = .040
        short = np.minimum(altitude/margin-1.,0.)
        face_energy += .32*(short**2).sum()
        altitude_grad = .64*short/margin
        da += altitude_grad*2/edge_len
        edge_grad = (-altitude_grad*altitude/edge_len**2)[:,None]*x
        def rot(t):
            return np.stack((t[:,1],-t[:,0]),axis=1)
        grad = np.zeros_like(v)
        scale = (da*.5*orientation)[:,None]
        for ix,out in ((a,vb-vc),(b,vc-va),(c,va-vb)):
            np.add.at(grad,ix,rot(out)*scale)
        np.add.at(grad,b,edge_grad)
        np.add.at(grad,a,-edge_grad)
        dif = v[li]-v[lj]
        dist = np.sqrt((dif*dif).sum(axis=1)).clip(.005)
        stiff = np.log(dist/expected_link)
        dg = .045 * 2 * stiff[:,None] * dif / dist[:,None]**2
        np.add.at(grad,li,dg)
        np.add.at(grad,lj,-dg)
        return face_energy+.045*(stiff**2).sum(),grad[~fixed].ravel()

    out = minimize(energy,nodes[~fixed].ravel(),jac=True,method="L-BFGS-B",
                   options=dict(maxiter=1200,ftol=1e-11,gtol=1e-6))
    nodes[~fixed] = out.x.reshape(-1,2)
    return nodes[:n]*H, faces


def rounded_shore(graph, points, shape):
    """Round coastline junctions and give both incident edges the same tangent."""
    coast = defaultdict(list)
    for a,b,faces in graph["edges"]:
        if len(faces)==2 and sum(graph["provinces"][k]["water"] for k in faces)==1:
            coast[a].append(b)
            coast[b].append(a)
    rounded=points.copy()
    for a,keys in coast.items():
        if len(keys)!=2:
            continue
        u,v=points[keys]-points[a]
        lu,lv=np.linalg.norm(u),np.linalg.norm(v)
        bisector=u/lu+v/lv
        cos=float(np.dot(u,v)/(lu*lv))
        if cos>-.23 and np.linalg.norm(bisector)>.01:
            cut=min(125,.29*min(lu,lv))*shape*np.clip((cos+.23)/.93,0,1)
            rounded[a]+=cut*bisector/np.linalg.norm(bisector)
    tangents={}
    for a,keys in coast.items():
        if len(keys)==2:
            u,v=rounded[keys]-rounded[a]
            vector=(u/np.linalg.norm(u)-v/np.linalg.norm(v))
            if np.linalg.norm(vector)>.01:
                tangents[a]=vector/np.linalg.norm(vector)
    return rounded,tangents


def borders(graph, points, amount=1.0, tangent=None, rounding=0.):
    tangent = tangent or {}
    geoms = [LineString([points[a],points[b]]) for a,b,_ in graph["edges"]]
    curves = {}
    for i,(a,b,keys) in enumerate(graph["edges"]):
        pa,pb = points[a],points[b]
        d = pb-pa
        length = float(np.linalg.norm(d))
        assert length>3, (a,b,length)
        internal = len(keys)==2
        coast = internal and sum(graph["provinces"][k]["water"] for k in keys)==1
        sea = internal and all(graph["provinces"][k]["water"] for k in keys)
        if not internal:
            curve = [pa,pb]
        else:
            neighbors = [(j,row) for j,row in enumerate(graph["edges"]) if j!=i and
                         (a in row[:2] or b in row[:2])]
            nearest = min((geoms[i].distance(geoms[j]) for j,row in enumerate(graph["edges"])
                          if j != i and not ({a,b} & set(row[:2]))),default=length)
            cap = min(length*(.21 if coast else .075 if not sea else .031),nearest*.35)
            near_a,near_b=1.,1.
            for j,(c,e,_) in neighbors:
                item,other = (a,e if c==a else c) if a in (c,e) else (b,e if c==b else c)
                u = points[other]-points[item]
                t = d if item==a else -d
                cos = float(np.dot(u,t)/(np.linalg.norm(u)*length))
                keep = max(.15,np.sqrt(.5*(1-np.clip(cos,-1,1))))
                if item==a:near_a=min(near_a,keep)
                else:near_b=min(near_b,keep)
            step=9 if coast else 13
            t=np.linspace(0.,1.,max(4,int(length/step)+1))
            rng=np.random.default_rng(SEED+i*31)
            phase=rng.uniform(0.,2*np.pi,4)
            taper=np.sin(np.pi*t)**1.25
            rough=(.66*np.sin(2*np.pi*t+phase[0])+.29*np.sin(4*np.pi*t+phase[1])+
                   (.18 if coast else .21)*np.sin(7*np.pi*t+phase[2])+
                   (.09 if coast else .06)*np.sin(18*np.pi*t+phase[3]))
            swing=np.clip(cap*amount*taper*rough,
                          -np.minimum(t*length*.43*near_a,(1-t)*length*.43*near_b),
                          np.minimum(t*length*.43*near_a,(1-t)*length*.43*near_b))
            base = pa+t[:,None]*d
            if coast and rounding:
                def steer(node):
                    if node not in tangent: return d/3
                    along=tangent[node]
                    turn=along if np.dot(along,d)>=0 else -along
                    return d*(1-rounding)/3+turn*(rounding*length*.24)
                u=t[:,None]
                c1,c2=pa+steer(a),pb-steer(b)
                base=(1-u)**3*pa+3*(1-u)**2*u*c1+3*(1-u)*u**2*c2+u**3*pb
            curve=base+swing[:,None]*np.array((-d[1],d[0]))/length
        path=[]
        for pt in curve:
            xy=tuple(map(int,np.rint(pt)))
            if not path or xy!=path[-1]: path.append(xy)
        curves[a,b]=path
        curves[b,a]=path[::-1]
    return curves


def new_board(graph):
    points,rings = embed(graph)
    # Give the open eastern seas room to the left of the HUD. The map keeps
    # the same rectangular frame. This one-dimensional transform is monotone.
    u = points[:,0]/W
    points[:,0] -= W*.88 * u**3 * (1-u)
    for shape in (1.,.72,.48,0.):
        rounded,tangents=rounded_shore(graph,points,shape)
        for amount in (1.,.72,.46,0.):
            curves=borders(graph,rounded,amount,tangents,shape)
            cells={k:Polygon([p for a,b in zip(nodes,nodes[1:]+nodes[:1]) for p in curves[a,b][:-1]])
                   for k,nodes in rings.items()}
            if (all(p.is_valid and p.area>0 for p in cells.values()) and
                    coverage_is_valid(list(cells.values())) and sum(p.area for p in cells.values())==W*H):
                return rounded,cells,curves,(shape,amount)
    raise ValueError("No valid original embedding")


def path(g):
    xy=[tuple(map(int,p)) for p in list(g.exterior.coords)[:-1]]
    x,y=xy[0]
    return f'M{x} {y}' + ''.join(f'l{a-x} {b-y}' for (x,y),(a,b) in zip(xy,xy[1:])) + 'z'


def rules(graph, cells=None):
    incident=defaultdict(set)
    for a,b,keys in graph["edges"]:
        incident[a].update(keys)
        incident[b].update(keys)
    model=graph["provinces"]
    coast=set()
    for a,b,keys in graph["edges"]:
        if len(keys)==2 and sum(model[k]["water"] for k in keys)==1:
            coast.update(k for k in keys if not model[k]["water"])
    kinds={k:"sea" if p["water"] else "coastal" if k in coast else "land" for k,p in model.items()}
    links={}
    for a,b,keys in graph["edges"]:
        if len(keys)!=2:continue
        k,l=sorted(keys)
        land=not model[k]["water"] and not model[l]["water"]
        water=not land or (k in coast and l in coast and any(model[j]["water"] for j in incident[a]|incident[b]))
        links[k,l]=(land,water)
    if cells is not None:
        from itertools import combinations
        from shapely import unary_union
        sea=unary_union([cells[k] for k,p in model.items() if p["water"]])
        coast_line=sea.boundary.difference(FRAME.boundary)
        observed={}
        lengths=[]
        for a,b in combinations(sorted(cells),2):
            common=cells[a].intersection(cells[b])
            if common.length>0:
                land=not model[a]["water"] and not model[b]["water"]
                observed[a,b]=(land,not land or (a in coast and b in coast and common.intersects(coast_line)))
                lengths.append(common.length)
        assert observed==links, (observed.keys()^links.keys(),[k for k in observed.keys() & links.keys() if observed[k]!=links[k]])
        assert min(lengths)>60
    assert len(links)==176
    return kinds,links


def geometry(graph, cells):
    kinds, links=rules(graph,cells)
    sites={"unit":{},"sc":{},"dislodged":{}}
    provinces=[]
    reach=[]
    for key,p in cells.items():
        dot=maximum_inscribed_circle(p,tolerance=.5).coords[0]
        clear=p.intersection(box(0,0,W-416,H))
        inland=maximum_inscribed_circle(clear,tolerance=.5)
        x,y=[round(t,1) for t in (dot if dot[0]<W-500 else inland.coords[0])]
        anchor=Point(x,y)
        assert p.contains(anchor)
        distance=p.boundary.distance(anchor)
        reach.append((key,round(distance,2),round(inland.length,2),x,y))
        sites["unit"][key]=[x,y]
        if graph["provinces"][key]["centre"]:
            sites["sc"][key]=[x,y]
        sites["dislodged"][key]=[round(x+16,1),round(y-16,1)]
        provinces.append({"id":key,"kind":kinds[key],"path":path(p),"label":dict(x=x,y=y+45,angle=0)})
    data=dict(version=1,width=W,height=H,projection="local",provinces=provinces,decor=[],anchors=sites,
              attribution=["Procedural terrain and original embedding for Waltz of Empires."],
              verify=dict(minSharedBorder=60.0))
    return data,links,sorted(reach,key=lambda item:item[1])


def fit_camera_sites(data, cells, reach):
    """Keep the southern targets clear of the order prompt on short screens."""
    anchors = data["anchors"]
    provinces = {p["id"]: p for p in data["provinces"]}
    hints = {"bay": (2312, 2245), "eth": (1573, 2191)}
    reserves = {}
    for key, hint in hints.items():
        assert provinces[key]["kind"] == "sea" and key not in anchors["sc"]
        province = cells[key]
        safe = province.buffer(-102).intersection(box(100, 100, W - 416, H - 100))
        x, y = (round(t, 1) for t in nearest_points(Point(hint), safe)[1].coords[0])
        anchors["unit"][key] = [x, y]
        anchors["dislodged"][key] = [round(x + 16, 1), round(y - 16, 1)]
        provinces[key]["label"] = {"x": x, "y": y + 45, "angle": 0}
        reserves[key] = (round(province.boundary.distance(Point(x, y)), 2), x, y)
    for index, (key, _, radius, _, _) in enumerate(reach):
        if key in reserves:
            boundary, x, y = reserves[key]
            reach[index] = (key, boundary, radius, x, y)
    reach.sort(key=lambda item: item[1])


def save_json(p,model):
    p.write_text(json.dumps(model,sort_keys=True,separators=(",",":"))+"\n")
