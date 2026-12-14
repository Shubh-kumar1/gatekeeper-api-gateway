"""Record a local crash drill from live supervisor telemetry."""
import json, time, sys, urllib.request as http
from PIL import Image, ImageDraw, ImageFont
import imageio_ffmpeg as video
url='http://127.0.0.1:18503/'
def request(action):
    headers={'Origin':url[:-1], 'X-Test':'local'}
    req=http.Request(url+action,headers=headers,method='GET' if action=='state' else 'POST')
    with http.urlopen(req,timeout=4) as r:
        return json.load(r)
def font(n):
    return ImageFont.truetype(sys.argv[2],n)
if __name__=='__main__':
    initial=request('state')
    assert all(n['state']=='ready' for n in initial['nodes']) and not initial['rolling']
    writer=video.write_frames(sys.argv[1],(960,544),fps=2,codec='libx264',quality=7)
    writer.send(None)
    succeeded = failed = 0
    start=time.monotonic()
    try:
        for i in range(110):
            time.sleep(max(0,start+i/2-time.monotonic()))
            if i==24:
                request('crash')
            try:
                with http.urlopen('http://127.0.0.1:18500/edge-tools/catalog',timeout=3) as r:
                    assert r.status == 200 and json.load(r)['release'] == 'blue'
                    succeeded += 1
            except Exception:
                failed += 1
            s=request('state')
            image=Image.new('RGB',(960,544),'#f7f6f1')
            d=ImageDraw.Draw(image)
            def label(x,y,t,n=19,c='#202924'):
                d.text((x,y),str(t),font=font(n),fill=c)
            label(32,24,'GateKeeper   /   Replica failover',32)
            label(810,30,f'{i/2:04.1f} s')
            label(32,84,'GET /edge-tools/catalog   ·   upstream attempts per second')
            for j,node in enumerate(s['nodes']):
                y=134+j*87
                label(32,y,f"gw-{node['id']}   {node['state']}   PID {node['pid'] or '-'}")
                label(824,y,str(node['rps'])+' /s')
                d.rectangle((32,y+34,920,y+54),fill='#dce3de')
                if node['rps']:
                    d.rectangle((32,y+34,32+min(888,node['rps']*14),y+54),fill='#006650')
            label(32,322,f"HTTP 200  {succeeded}    Failed  {failed}    GET retries  {s['retries']-initial['retries']}     Proxy / 5xx errors  {s['errors']-initial['errors']}")
            for j,e in enumerate(s['events'][:4]):
                label(32,377+34*j,e['time']+'    '+e['message'],18,'#006650')
            writer.send(image.tobytes())
    finally:
        writer.close()
        print(succeeded, failed, s["events"][:3])
