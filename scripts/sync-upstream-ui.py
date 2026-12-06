"""Copy Sonora's actual fonts, icon geometry and neutral theme tokens into Android resources."""
from pathlib import Path
import re
import shutil
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT.parent / 'sonora-zh-tw'
RES = ROOT / 'app/src/main/res'
NS = 'http://schemas.android.com/apk/res/android'
ET.register_namespace('android', NS)

def attr(name, value):
    return ('{' + NS + '}' + name, str(value))

def vector(source, destination):
    svg = ET.parse(source).getroot()
    _, _, width, height = svg.get('viewBox').split()
    output = ET.Element('vector', dict([attr('width', width+'dp'), attr('height', height+'dp'), attr('viewportWidth',width),attr('viewportHeight',height)]))
    for node in svg:
        tag=node.tag.split('}')[-1]
        a=node.attrib
        if tag=='path':
            d=a['d']
        elif tag=='line':
            d=f'M{a["x1"]},{a["y1"]} L{a["x2"]},{a["y2"]}'
        elif tag in ('polyline','polygon'):
            points=a['points'].split()
            d='M'+points[0]+' L'+' '.join(points[1:])+(' Z' if tag=='polygon' else '')
        elif tag=='circle':
            x,y,r=map(float,(a['cx'],a['cy'],a['r']))
            d=f'M{x-r},{y} a{r},{r} 0,1 0,{r*2},0 a{r},{r} 0,1 0,{-r*2},0'
        elif tag=='rect':
            x,y,w,h=[float(a.get(k,0)) for k in ('x','y','width','height')]
            radius=float(a.get('rx',0))
            d=f'M{x+radius},{y} h{w-2*radius} q{radius},0 {radius},{radius} v{h-2*radius} q0,{radius} {-radius},{radius} h{-w+2*radius} q{-radius},0 {-radius},{-radius} v{-h+2*radius} q0,{-radius} {radius},{-radius} Z'
        else:
            raise ValueError(f'Unhandled SVG element {tag}: {source}')
        attributes=dict([attr('pathData',d)])
        for key in ('fill','stroke','stroke-width','stroke-linecap','stroke-linejoin'):
            value=a.get(key,svg.get(key))
            if value is None: continue
            key={'fill':'fillColor','stroke':'strokeColor','stroke-width':'strokeWidth','stroke-linecap':'strokeLineCap','stroke-linejoin':'strokeLineJoin'}[key]
            value={'none':'#00000000','currentColor':'#FFFFFFFF','white':'#FFFFFFFF','black':'#FF000000'}.get(value,value)
            attributes.update([attr(key,value)])
        ET.SubElement(output,'path',attributes)
    ET.indent(output)
    ET.ElementTree(output).write(destination,encoding='utf-8',xml_declaration=True)

icons={'play':'play','pause':'pause','previous':'skip-back','next':'skip-forward','shuffle':'shuffle','repeat':'repeat',
       'repeat_one':'repeat-one','search':'search','settings':'settings','close':'x','heart':'heart','heart_filled':'heart-filled',
       'music':'music-2','menu':'panel-left-close','queue':'list-music','user':'circle-user-round','home':'house','history':'rotate-ccw-clock',
       'chevron':'chevron-down','album':'disc-3','artist':'user','sidebar':'panel-left-open','back':'chevron-left',
       'forward':'chevron-right','more':'ellipsis'}
for target,name in icons.items():
    vector(UPSTREAM/f'assets/icons/lucide/{name}.svg',RES/f'drawable/up_{target}.xml')
vector(UPSTREAM/'assets/windows/sonora.svg',RES/'drawable/ic_sonora.xml')
(RES/'font').mkdir(exist_ok=True)
for face in ('Regular','Medium','SemiBold','Bold'):
    shutil.copyfile(UPSTREAM/f'assets/fonts/Inter-{face}.ttf',RES/f'font/inter_{face.lower()}.ttf')
source=(UPSTREAM/'crates/ui/src/theme.rs').read_text(encoding='utf-8')
# The desktop follows the system appearance; Android does the same with values/ and values-night/.
for function,folder in (('light','values'),('dark','values-night')):
    body=source.split(f'pub fn {function}() -> Self {{',1)[1].split('\n    }',1)[0]
    colors={name:('#'+value if kind=='rgb' else '#'+value[-2:]+value[:-2]) for name,kind,value in re.findall(r'(\w+): (rgb|rgba)\(0x([a-fA-F0-9]+)\)',body)}
    resources=ET.Element('resources')
    for name,color in colors.items():ET.SubElement(resources,'color',{'name':'up_'+name}).text=color
    (RES/folder).mkdir(exist_ok=True)
    ET.indent(resources);ET.ElementTree(resources).write(RES/folder/'upstream_colors.xml',encoding='utf-8',xml_declaration=True)
print(f'Synced {len(icons)} original Lucide icons, Sonora logo, 4 Inter fonts and Theme.light/Theme.dark colors.')
