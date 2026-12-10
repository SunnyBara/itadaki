#!/usr/bin/env python3
"""Appels d'outils natifs : vrai Spring AI/Ollama, H2 isolée, recettes de validation explicitement étiquetées."""
import argparse,copy,hashlib,json,socket,subprocess,threading,time,urllib.request,unicodedata
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from benchmark import http_json,infer_photo,sha256,ROOT

def main():
 p=argparse.ArgumentParser();p.add_argument('--output',type=Path,required=True);a=p.parse_args();out=a.output.resolve()
 if out.exists() and any(out.iterdir()):raise RuntimeError('Utiliser un dossier vide')
 (out/'raw').mkdir(parents=True,exist_ok=True);traces=[]
 class Proxy(BaseHTTPRequestHandler):
  def log_message(self,*a):pass
  def forward(self):
   if self.headers.get('Transfer-Encoding','').lower()=='chunked':
    chunks=[]
    while True:
     size=int(self.rfile.readline().split(b';',1)[0].strip(),16)
     if size==0:
      while self.rfile.readline().strip():pass
      break
     chunks.append(self.rfile.read(size));self.rfile.read(2)
    body=b''.join(chunks)
   else:body=self.rfile.read(int(self.headers.get('Content-Length',0))) or None
   started=time.monotonic()
   req=urllib.request.Request('http://localhost:11434'+self.path,data=body,method=self.command,headers={'Content-Type':'application/json'})
   try:
    with urllib.request.urlopen(req,timeout=190) as r:data=r.read();status=r.status
   except urllib.error.HTTPError as e:data=e.read();status=e.code
   if self.path=='/api/chat':
    request=json.loads(body);record=copy.deepcopy(request)
    for m in record.get('messages',[]):
     if 'images' in m:m['images']=['image transmise, base64 non archivé']
    traces.append({'request':record,'response':json.loads(data),'status':status,'seconds':round(time.monotonic()-started,3)})
   self.send_response(status);self.send_header('Content-Type','application/json');self.end_headers();self.wfile.write(data)
  do_GET=forward;do_POST=forward
 proxy=ThreadingHTTPServer(('127.0.0.1',0),Proxy);threading.Thread(target=proxy.serve_forever,daemon=True).start()
 with socket.socket() as sock:sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
 base=f'http://127.0.0.1:{port}';jar=ROOT.parent/'itadaki/target/itadaki-1.0.0-SNAPSHOT.jar'
 run={'runnerSha256':sha256(Path(__file__)),'ollamaModel':next(m for m in http_json('http://localhost:11434','/api/tags')['models'] if m['name']=='qwen3-vl:4b-instruct'),'jarSha256':sha256(jar),'model':http_json('http://localhost:11434','/api/show',payload={'model':'qwen3-vl:4b-instruct'})['capabilities'],'base':base,'checks':[],'cases':[]}
 def save():
  (out/'resultats.json').write_text(json.dumps(run,ensure_ascii=False,indent=2)+'\n');(out/'traces-ollama.json').write_text(json.dumps(traces,ensure_ascii=False,indent=2)+'\n')
 def check(name,value):
  run['checks'].append({'name':name,'passed':bool(value)});save();print(('OK ' if value else 'ÉCHEC ')+name,flush=True)
  if not value:raise AssertionError(name)
 def record(name,value):
  (out/'raw'/(name+'.json')).write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n');return value
 def native_names(start):return [c['function']['name'] for t in traces[start:] for c in t['response'].get('message',{}).get('tool_calls',[])]
 log=(out/'application.log').open('w');process=subprocess.Popen(['java','-jar',str(jar),f'--server.port={port}',
  '--spring.datasource.url=jdbc:h2:mem:recipe_tools;DB_CLOSE_DELAY=-1','--spring.jpa.hibernate.ddl-auto=create-drop',
  '--itadaki.ai.mode=ollama','--spring.ai.model.chat=ollama','--spring.ai.ollama.chat.options.model=qwen3-vl:4b-instruct',
  f'--spring.ai.ollama.base-url=http://127.0.0.1:{proxy.server_port}'],cwd=ROOT.parent/'itadaki',stdout=log,stderr=subprocess.STDOUT)
 try:
  for _ in range(100):
   try:run['configuration']=http_json(base,'/api/config',timeout=1);break
   except OSError:time.sleep(.4)
  else:raise RuntimeError('Application indisponible')
  photo=record('repas-validation',infer_photo(base,{'image':'photos/05.png'}));meal=photo['id'];ids=[]
  parts=[{'foodId':i,'grams':100} for i in ['ciqual:2025:20037','ciqual:2025:20353','ciqual:2025:9811','ciqual:2025:28900']]
  for n,extra in [(4,[]),(5,[{'foodId':'ciqual:2025:17270','grams':10}]),(6,[{'foodId':'ciqual:2025:17270','grams':10},{'foodId':'ciqual:2025:19033','grams':50}])]:
   body={'name':f'VALIDATION — Pâtes jambon petits pois carottes {n} ingrédients','ingredients':parts+extra,'preparedWeightGrams':sum(x['grams'] for x in parts+extra),'servings':1,'provenance':{'type':'PERSONAL','publisher':'Recette personnelle déclarée pour validation en base éphémère'}}
   calculated=http_json(base,f'/api/meals/{meal}/recipe',payload=body)
   saved=http_json(base,f'/api/meals/{meal}/recipe/save',payload={'name':body['name'],'confirmed':True,'analysisRevision':calculated['analyses'][-1]['revision']})
   ids.append(saved['analyses'][-1]['estimate']['reference']['id'])
  run['fixtureRecipeIds']=ids
  requests=[('phrase-avec-fautes',{'prompt':"j'ai des petits pois des carrottes des pattes du jambon tu me proposes quoi comme recette possible ?",'availableIngredients':[],'publisher':'PERSONAL','searchPublicApi':False,'mode':'INGREDIENTS'}),
   ('phrase-variante',{'prompt':'Avec du jambon, des pâtes, des carottes et des petits pois, quelles recettes peux-tu trouver ?', 'availableIngredients':[],'publisher':'PERSONAL','searchPublicApi':False,'mode':'INGREDIENTS'}),
   ('consultation-detail',{'prompt':'Avec petits pois, carottes, pâtes et jambon, trouve une recette et consulte ses quantités avant de la proposer.', 'availableIngredients':['petits pois','carottes','pâtes','jambon'],'publisher':'PERSONAL','searchPublicApi':False,'mode':'INGREDIENTS'}),
   ('aucun-resultat',{'prompt':"Je n'ai que des pommes. Quelle recette puis-je faire ?",'availableIngredients':['pomme'],'publisher':'PERSONAL','searchPublicApi':False,'mode':'INGREDIENTS'}),
   ('sources-publiques',{'prompt':'Cherche une recette de pâtes sur TheMealDB et propose un résultat sourcé.','availableIngredients':[],'publisher':'TheMealDB','searchPublicApi':True,'mode':'DISH'}),
   ('phrase-web',{'prompt':"j'ai des petits pois des carrottes des pattes du jambon tu me proposes quoi comme recette possible ?", 'availableIngredients':[],'publisher':'TheMealDB','searchPublicApi':True,'mode':'INGREDIENTS'}),
]
  for name,request in requests:
   print('CAS '+name,flush=True);start=len(traces);t=time.monotonic();result=record(name,http_json(base,'/api/recipes/search',payload=request,timeout=230))
   calls=native_names(start);run['cases'].append({'name':name,'request':request,'seconds':round(time.monotonic()-t,3),'nativeTools':calls,'result':result})
   check(name+' : appel natif demandé par le modèle','searchRecipes' in calls)
   check(name+' : trace d’exécution des outils',len(result['toolCalls'])>=1)
   check(name+' : réponse française non vide',bool(result.get('answer')))
   if name in ['phrase-avec-fautes','phrase-variante']:
    def norm(s):return ''.join(c for c in unicodedata.normalize('NFD',s.lower()) if not unicodedata.combining(c))
    understood=' '.join(norm(s) for s in result['interpretedIngredients'])
    check('Quatre ingrédients compris malgré les fautes',all(s in understood for s in ['pois','carotte','pate','jambon']) and len(result['interpretedIngredients'])==4)
    check('Propositions consultées et évaluées',bool(result['suggestions']) and all(s['recipe']['id'] in ids and s['assessment'] for s in result['suggestions']))
   elif name=='consultation-detail':
    check('Consultation du détail demandée par le modèle','readRecipe' in calls and bool(result['suggestions']))
   elif name=='phrase-web':
    check('Demande libre : sources publiques et couverture vérifiables',all(s['recipe']['id'].startswith('mealdb:') and s['assessment'] for s in result['suggestions']))
   elif name=='aucun-resultat':check('Aucune recette inventée',not result['suggestions'])
   else:check('Sources publiques réellement consultées',bool(result['suggestions']) and all(s['recipe']['id'].startswith('mealdb:') and s['recipe']['provenance']['sourceUrl'] for s in result['suggestions']))
  check('Pas de sauvegarde automatique',len(http_json(base,'/api/catalog/recipes'))==3)
  run['passed']=True
 except BaseException as e:run['passed']=False;run['error']=str(e);raise
 finally:
  save();process.terminate()
  try:process.wait(timeout=12)
  except subprocess.TimeoutExpired:process.kill()
  log.close();proxy.shutdown();proxy.server_close()
 print('RÉSULTAT '+str(out/'resultats.json'),flush=True)
if __name__=='__main__':main()
