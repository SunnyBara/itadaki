#!/usr/bin/env python3
"""Reconstruire l'extrait Ciqual à partir des quatre XML officiels vérifiés."""
import argparse, collections, hashlib, json, re, urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
p=argparse.ArgumentParser(description=__doc__)
p.add_argument('--input-dir',type=Path,required=True)
p.add_argument('--download',action='store_true',help='Télécharger les quatre fichiers officiels absents')
p.add_argument('--output',type=Path,default=ROOT/'itadaki/src/main/resources/nutrition/ciqual-2025.json')
a=p.parse_args()
metadata=json.loads((ROOT/'sources/ciqual-2025-provenance.json').read_text())
a.input_dir.mkdir(parents=True,exist_ok=True)
for item in metadata['files']:
    path=a.input_dir/item['filename']
    if not path.exists() and a.download:
        with urllib.request.urlopen(item['downloadUrl'],timeout=120) as response:
            path.write_bytes(response.read())
    data=path.read_bytes()
    if hashlib.md5(data).hexdigest()!=item['md5'] or hashlib.sha256(data).hexdigest()!=item['sha256']:
        raise SystemExit('Empreinte incorrecte : '+str(path))
def rows(path,tag):
    for _,element in ET.iterparse(path,events=['end']):
        if element.tag==tag:
            yield {c.tag:(c.text or '').strip() for c in element}
            element.clear()
foods=list(rows(a.input_dir/'alim_2025_11_03.xml','ALIM'))
keys={'328':('energyKcal','Énergie'),'25000':('proteinGrams','Protéines'),
      '31000':('carbohydrateGrams','Glucides'),'40000':('fatGrams','Lipides')}
values=collections.defaultdict(dict);notes=collections.defaultdict(list)
for line in rows(a.input_dir/'compo_2025_11_03.xml','COMPO'):
    constituent=keys.get(line['const_code'])
    if not constituent:continue
    key,label=constituent;code=line['alim_code'];raw=line['teneur'].replace(',','.')
    if re.fullmatch(r'\d+(?:\.\d+)?',raw):value=float(raw)
    elif raw.lower()=='traces':
        value=0.0;notes[code].append(label+' : traces, approximées à 0 g pour le calcul')
    else:
        value=None;notes[code].append(label+' : '+line['teneur'])
    values[code][key]=value
result=[]
for food in foods:
    code=food['alim_code']
    result.append({'id':'ciqual:2025:'+code,'code':code,'name':food['alim_nom_fr'],
        'englishName':food.get('alim_nom_eng',''),'groupCode':food['alim_grp_code'],
        'sourceName':'Anses — Ciqual 2025','sourceVersion':'2025 / 03-11-2025',
        'sourceUrl':'https://doi.org/10.57745/RDMHWY','notes':'; '.join(notes[code]),
        **{key:values[code].get(key) for key,_ in keys.values()}})
metadata['files']=[{key:item[key] for key in ('filename','sha256')} for item in metadata['files']]
metadata['foods']=result
a.output.parent.mkdir(parents=True,exist_ok=True)
a.output.write_text(json.dumps(metadata,ensure_ascii=False,separators=(',',':')))
print(len(result),'aliments ;',sum(all(f[key] is not None for key,_ in keys.values()) for f in result),'fiches utilisables')
