"""Read-only public YouTube catalogue probe. Does not authenticate or fetch media streams."""
import json,re,urllib.request
headers={'User-Agent':'Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/142.0.0.0 Mobile Safari/537.36','Origin':'https://music.youtube.com','Referer':'https://music.youtube.com/'}
def read(url,data=None):
    req=urllib.request.Request(url,data=data,headers={**headers,'Content-Type':'application/json'})
    with urllib.request.urlopen(req,timeout=25) as response:return response.read().decode('utf-8')
page=read('https://music.youtube.com/')
version=re.search(r'"INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"',page).group(1)
body={'context':{'client':{'clientName':'WEB_REMIX','clientVersion':version,'hl':'zh-TW','gl':'TW'}},'query':'Beethoven','params':'EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D'}
response=json.loads(read('https://music.youtube.com/youtubei/v1/search?prettyPrint=false',json.dumps(body).encode()))
def walk(node):
    if isinstance(node,list):return sum(walk(n) for n in node)
    if not isinstance(node,dict):return 0
    item=node.get('musicResponsiveListItemRenderer',{})
    found=bool(item.get('playlistItemData',{}).get('videoId'))
    return int(found)+sum(walk(n) for n in node.values())
print('Public YouTube Music catalogue: client version',version,'; playable video IDs:',walk(response))
