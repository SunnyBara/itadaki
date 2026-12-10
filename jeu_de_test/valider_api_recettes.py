#!/usr/bin/env python3
"""Vraies recettes API JSON + vrai modèle Ollama ; H2 éphémère, journal personnel intact."""
import argparse,copy,json,shutil,socket,subprocess,threading,time,urllib.request,urllib.error
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from benchmark import http_json,sha256,ROOT

def main():
 p=argparse.ArgumentParser();p.add_argument('--output',type=Path,required=True);a=p.parse_args();out=a.output.resolve()
 if out.exists() and any(out.iterdir()):raise RuntimeError('Utiliser un dossier neuf')
 (out/'raw').mkdir(parents=True,exist_ok=True)
 traces=[]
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
   (out/'traces-ollama.json').write_text(json.dumps(traces,ensure_ascii=False,indent=2)+'\n')
   self.send_response(status);self.send_header('Content-Type','application/json');self.end_headers();self.wfile.write(data)
  do_GET=forward;do_POST=forward
 proxy=ThreadingHTTPServer(('127.0.0.1',0),Proxy);threading.Thread(target=proxy.serve_forever,daemon=True).start()
 with socket.socket() as sock:sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
 base=f'http://127.0.0.1:{port}';jar=ROOT.parent/'itadaki/target/itadaki-1.0.0-SNAPSHOT.jar'
 artifacts=Path('/private/tmp/itadaki-api-artifacts');artifacts.mkdir(exist_ok=True)
 pinned=artifacts/(sha256(jar)+'.jar')
 if not pinned.exists():shutil.copy2(jar,pinned)
 jar=pinned
 run={'runnerSha256':sha256(Path(__file__)),'jarSha256':sha256(jar),'model':next(m for m in http_json('http://localhost:11434','/api/tags')['models'] if m['name']=='qwen3-vl:4b-instruct'),'checks':[],'cases':[],'limits':['Essais ciblés réels, pas une preuve de fiabilité générale du modèle.','API V1 : combinaison locale de filtres mono-ingrédient, pas API V2 payante.']}
 def save():(out/'resultats.json').write_text(json.dumps(run,ensure_ascii=False,indent=2)+'\n')
 def check(name,value):
  run['checks'].append({'name':name,'passed':bool(value)});save();print(('OK ' if value else 'ÉCHEC ')+name,flush=True)
  if not value:raise AssertionError(name)
 def search(name,request):
  print('CAS '+name,flush=True);start=time.monotonic();result=http_json(base,'/api/recipes/search',payload=request,timeout=240)
  (out/'raw'/(name+'.json')).write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
  run['cases'].append({'name':name,'request':request,'seconds':round(time.monotonic()-start,3),'response':result});save();return result
 def validate(result):
  read={json.loads(t['arguments'])['recipeId'] for t in result['toolCalls'] if t['name']=='readRecipe'}
  check('Toutes les propositions ont été lues par le modèle',bool(result['suggestions']) and all(s['recipe']['id'] in read for s in result['suggestions']))
  check('Sources exclusivement API TheMealDB',all(s['recipe']['id'].startswith('mealdb:') and s['recipe']['provenance']['sourceUrl'].startswith('https://www.themealdb.com/api/json/v1/1/lookup.php?i=') for s in result['suggestions']))
  check('Évaluations expliquées et manquants conservés',all(s['assessment']['explanation'] and (not s['missingIngredients'] or s['assessment']['relevance']!='READY') for s in result['suggestions']))
 log=(out/'application.log').open('w');process=subprocess.Popen(['java','-jar',str(jar),f'--server.port={port}',
  '--spring.datasource.url=jdbc:h2:mem:recettesapi;DB_CLOSE_DELAY=-1','--spring.jpa.hibernate.ddl-auto=create-drop',
  '--itadaki.ai.mode=ollama','--spring.ai.model.chat=ollama','--spring.ai.ollama.chat.options.model=qwen3-vl:4b-instruct',
  f'--spring.ai.ollama.base-url=http://127.0.0.1:{proxy.server_port}'],cwd=ROOT.parent/'itadaki',stdout=log,stderr=subprocess.STDOUT)
 try:
  for _ in range(120):
   if process.poll() is not None:raise RuntimeError('Application arrêtée')
   try:run['configuration']=http_json(base,'/api/config',timeout=1);break
   except OSError:time.sleep(.4)
  else:raise RuntimeError('Démarrage trop long')
  check('Mode réel Ollama',run['configuration']['mode']=='ollama')
  result=search('lasagnes-inventaire-partiel',{'prompt':"J'ai des\n- Pâtes à lasagnes\n- Viande de bœuf hachée\n- Sauce tomate. Propose une recette pertinente et explique ce qui manque.",'availableIngredients':[],'publisher':'TheMealDB','searchPublicApi':True,'mode':'INGREDIENTS'})
  check('Trois ingrédients compris',len(result['interpretedIngredients'])==3);validate(result)
  check('Une recette sous 80 % est proposée avec des manquants',any(s['ingredientCoverage']<.8 and s['missingIngredients'] and s['assessment']['relevance']=='ADAPT' for s in result['suggestions']))
  check('La base lasagnes est conservée',any('lasagn' in s['recipe']['name'].lower() for s in result['suggestions']))
  check('Pas de noms techniques dans la réponse',all(x not in result['answer'] for x in ['recipeIds','searchRecipes']))
  lasagne=next(s for s in result['suggestions'] if 'lasagn' in s['recipe']['name'].lower())
  check('Adaptation proposée distincte de la recette source',any(word in (result['answer']+' '+lasagne['assessment']['explanation']).lower() for word in ['simplifi','adapt']))
  source=lasagne['recipe']
  complete=search('inventaire-complet',{'prompt':'Retrouve cette recette et indique si je peux la faire : '+source['name'],'availableIngredients':[i['name'] for i in source['ingredients']],'publisher':'TheMealDB','searchPublicApi':True,'mode':'INGREDIENTS'});validate(complete)
  check('Inventaire complet : recette réalisable',any(s['recipe']['id']==source['id'] and not s['missingIngredients'] and s['assessment']['relevance']=='READY' for s in complete['suggestions']))
  no_inventory=search('sans-inventaire',{'prompt':'Propose une recette de pâtes et consulte ses ingrédients. Je ne précise pas ce que je possède.','availableIngredients':[],'publisher':'TheMealDB','searchPublicApi':True,'mode':'DISH'});validate(no_inventory)
  check('Recherche par nom : recette présentée sans évaluation d’inventaire',not no_inventory['interpretedIngredients'] and all(s['assessment']['relevance']=='MATCH' for s in no_inventory['suggestions']))
  for label,path,payload in [('Marmiton refusé','/api/recipes/search',{'prompt':'lasagnes','publisher':'Marmiton','searchPublicApi':True,'mode':'DISH'}),('Import HTML refusé','/api/recipes/import',{'recipeId':'https://www.marmiton.org/recettes/test.aspx'})]:
   try:http_json(base,path,payload=payload);code=200
   except RuntimeError as e:code=404 if 'HTTP 404:' in str(e) else 400 if 'HTTP 400:' in str(e) else 0
   check(label,code==(404 if path.endswith('/import') else 400))
  with urllib.request.urlopen(base+'/app.js') as r:ui=r.read().decode()
  check('Interface sans Marmiton, import HTML ni seuil',all(x not in ui for x in ['value="Marmiton"','recipe-import-form','80 %','seuil demandé']) and 'À compléter ou à adapter' in ui)
  check('Aucune recette sauvegardée automatiquement',http_json(base,'/api/catalog/recipes')==[])
  check('Aucun repas créé',http_json(base,'/api/meals')['totalElements']==0)
  run['passed']=True
 except BaseException as e:run['passed']=False;run['error']=str(e);raise
 finally:
  save();process.terminate()
  try:process.wait(timeout=12)
  except subprocess.TimeoutExpired:process.kill()
  log.close();proxy.shutdown();proxy.server_close()
 print('RÉSULTAT '+str(out/'resultats.json'),flush=True)
if __name__=='__main__':main()
