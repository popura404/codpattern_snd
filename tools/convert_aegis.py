"""Convert the supplied Blockbench project to the addon's mesh/animation resource.

Python standard library only. Bezier curves are sampled at 200 Hz; mesh faces,
per-face UVs and the two optional first-person preview arms are retained.
"""
import base64
import bisect
import hashlib
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'model-source/AEGIS_04_idle_view.bbmodel'
TARGET = ROOT / 'src/main/resources/assets/codpattern_snd'
FPS = 200


def rotate(v, angles):
    x, y, z = v
    for axis, degree in enumerate(angles):
        c, s = math.cos(math.radians(degree)), math.sin(math.radians(degree))
        if axis == 0: y, z = y*c-z*s, y*s+z*c
        elif axis == 1: x, z = x*c+z*s, -x*s+z*c
        else: x, y = x*c-y*s, x*s+y*c
    return [x, y, z]


def cubic(a, b, c, d, t):
    u = 1-t
    return u*u*u*a + 3*u*u*t*b + 3*u*t*t*c + t*t*t*d


def sample(keys, time, axis, default):
    if not keys: return default
    times = [k['time'] for k in keys]
    i = bisect.bisect_right(times, time)-1
    if i < 0: return float(keys[0]['data_points'][0]['xyz'[axis]])
    a = keys[i]
    av = float(a['data_points'][0]['xyz'[axis]])
    if i == len(keys)-1 or a.get('interpolation') == 'step': return av
    b = keys[i+1]
    bv = float(b['data_points'][0]['xyz'[axis]])
    at, bt = a['time'], b['time']
    if a.get('interpolation') != 'bezier' and b.get('interpolation') != 'bezier':
        return av + (bv-av)*(time-at)/(bt-at)
    x1 = at + a.get('bezier_right_time', [(bt-at)/3]*3)[axis]
    x2 = bt + b.get('bezier_left_time', [-(bt-at)/3]*3)[axis]
    lo, hi = 0., 1.
    for _ in range(25):
        mid = (lo+hi)/2
        if cubic(at, x1, x2, bt, mid) < time: lo = mid
        else: hi = mid
    y1 = av + a.get('bezier_right_value', [0]*3)[axis]
    y2 = bv + b.get('bezier_left_value', [0]*3)[axis]
    return cubic(av, y1, y2, bv, (lo+hi)/2)


def main():
    raw = SOURCE.read_bytes()
    project = json.loads(raw)
    elements = {e['uuid']: e for e in project['elements']}
    groups = {g['uuid']: g for g in project['groups']}
    bones = []
    clip = next(a for a in project['animations'] if a['name'] == 'use')
    frame_count = round(clip['length']*FPS)+1
    textures = project['textures']
    stats = dict(cubes=0, meshes=0, quads=0, previewArms=0)

    def face(bone, points, uvs, texture):
        if texture is None: return
        if len(points) == 3: points, uvs = points+[points[-1]], uvs+[uvs[-1]]
        assert len(points) == 4
        a = [points[1][i]-points[0][i] for i in range(3)]
        b = [points[2][i]-points[0][i] for i in range(3)]
        normal = [a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0]]
        length = math.sqrt(sum(n*n for n in normal))
        if length < 1e-10: return
        normal = [n/length for n in normal]
        tex = textures[int(texture)]
        vertices = []
        for point, uv in zip(points, uvs):
            vertices.extend([*(round((point[i]-bone['pivot'][i])/16, 6) for i in range(3)),
                             round(uv[0]/tex['uv_width'], 6), round(uv[1]/tex['uv_height'], 6)])
        bone['faces'].append([int(texture), *[round(n,6) for n in normal], *vertices])
        stats['quads'] += 1

    def geometry(bone, e):
        # Cameras only preview the positioning group in Blockbench; they are not game geometry.
        if e['type'] == 'camera': return
        origin, angles = e.get('origin',[0]*3), e.get('rotation',[0]*3)
        if e['type'] == 'mesh':
            stats['meshes'] += 1
            vertices = {k:[origin[i]+r for i,r in enumerate(rotate(v,angles))] for k,v in e['vertices'].items()}
            for f in e['faces'].values():
                ids = f['vertices']
                assert 3 <= len(ids) <= 4, 'Unexpected non-triangulated mesh face'
                face(bone, [vertices[k] for k in ids], [f['uv'][k] for k in ids], f.get('texture'))
            return
        assert e['type'] == 'cube'
        stats['cubes'] += 1
        if not e.get('export',True): stats['previewArms'] += 1
        x0,y0,z0=e['from']; x1,y1,z1=e['to']
        sides = {
            'north':[(x1,y0,z0),(x0,y0,z0),(x0,y1,z0),(x1,y1,z0)],
            'south':[(x0,y0,z1),(x1,y0,z1),(x1,y1,z1),(x0,y1,z1)],
            'east':[(x1,y0,z1),(x1,y0,z0),(x1,y1,z0),(x1,y1,z1)],
            'west':[(x0,y0,z0),(x0,y0,z1),(x0,y1,z1),(x0,y1,z0)],
            'up':[(x0,y1,z1),(x1,y1,z1),(x1,y1,z0),(x0,y1,z0)],
            'down':[(x0,y0,z0),(x1,y0,z0),(x1,y0,z1),(x0,y0,z1)]}
        for name, vertices in sides.items():
            f=e['faces'].get(name)
            if not f or f.get('texture') is None: continue
            transformed=[]
            for vertex in vertices:
                v=rotate([vertex[i]-origin[i] for i in range(3)],angles)
                transformed.append([v[i]+origin[i] for i in range(3)])
            u0,v0,u1,v1=f['uv']
            uv=[[u0,v1],[u1,v1],[u1,v0],[u0,v0]]
            for _ in range(int(f.get('rotation',0))//90): uv=uv[-1:]+uv[:-1]
            face(bone,transformed,uv,f['texture'])

    def visit(node, parent=-1, arm=False):
        group=groups[node['uuid']]
        arm=arm or group['name'] in ('left_hand','right_hand')
        bone={'name':group['name'],'parent':parent,'pivot':group.get('origin',[0]*3),
              'rotation':group.get('rotation',[0]*3),'arm':arm,'faces':[],'animation':[]}
        index=len(bones); bones.append(bone)
        tracks=clip['animators'].get(node['uuid'],{}).get('keyframes',[])
        channels={c:sorted([k for k in tracks if k['channel']==c],key=lambda k:k['time'])
                  for c in ('position','rotation','scale')}
        if tracks:
            for frame in range(frame_count):
                t=frame/FPS
                for channel, keys in channels.items():
                    for axis in range(3):
                        bone['animation'].append(round(sample(keys,t,axis,1 if channel=='scale' else 0),6))
        for child in node.get('children',[]):
            if isinstance(child,dict): visit(child,index,arm)
            else:
                e=elements[child]
                if e.get('export',True) or arm: geometry(bone,e)

    for node in project['outliner']:
        if isinstance(node,str) and elements[node]['type'] == 'camera': continue
        assert isinstance(node,dict), 'Every element must have an owning bone'
        visit(node)
    assert sum(bone['name'] == 'idle_view' for bone in bones) <= 1, 'idle_view must be unique'
    for i,t in enumerate(textures):
        data=base64.b64decode(t['source'].split(',',1)[1])
        target=TARGET / f'textures/item/aegis_{i}.png'
        target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(data)
    output={'format':1,'sourceSha256':hashlib.sha256(raw).hexdigest(),'fps':FPS,'length':clip['length'],
            'frameCount':frame_count,'stats':stats,'bones':bones}
    target=TARGET/'models/c4/aegis.json';target.parent.mkdir(parents=True,exist_ok=True)
    target.write_text(json.dumps(output,ensure_ascii=False,separators=(',',':')),encoding='utf-8')
    print(json.dumps({'sourceSha256':output['sourceSha256'],'bones':len(bones),'frames':frame_count,**stats,'resourceBytes':target.stat().st_size}))


if __name__=='__main__': main()
