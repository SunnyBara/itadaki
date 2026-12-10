#!/usr/bin/env python3
"""Comparaison locale via le vrai endpoint Spring AI, proxy Ollama observateur, H2 en mémoire."""
import argparse,base64,csv,hashlib,html,json,os,re,socket,statistics,subprocess,threading,time,unicodedata,urllib.error,urllib.request,uuid
from datetime import datetime
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from zoneinfo import ZoneInfo
ROOT=Path(__file__).resolve().parent
if ROOT==Path('/private/tmp'):ROOT=Path('/Users/sunnysoyer/Desktop/SPRING_IA/jeu_de_test')
OLLAMA=os.getenv('OLLAMA_BASE_URL','http://127.0.0.1:11434')
def sha(path):return hashlib.sha256(Path(path).read_bytes()).hexdigest()
def norm(value):return ''.join(c for c in unicodedata.normalize('NFKD',str(value).lower().replace('œ','oe').replace('pommes de terre','pomme de terre')) if not unicodedata.combining(c))
def matches(text,word):return re.search(r'(?<![a-z])'+re.escape(norm(word))+r'(?:s|es)?(?![a-z])',norm(text)) is not None
ALIASES={
 'chicken':['poulet','chicken'],'beef':['boeuf','beef','steak','hamburger patty','beef patty'],'pork':['porc','pork'],'sausage':['saucisse','sausage'],
 'salmon':['saumon','salmon'],'fish':['poisson','fish','cabillaud','cod'],'shrimp':['crevette','shrimp','prawn'],'bacon':['bacon','lardon'],
 'egg':['oeuf','egg'],'tofu':['tofu'],'rice':['riz','rice'],'pasta':['pates','pasta','penne','macaroni','spaghetti'],
 'greens':['salade','salad','laitue','lettuce','romaine','roquette','rocket','arugula','epinard','spinach','mixed greens'],
 'chickpea':['pois chiche','chickpea','garbanzo'],'lentil':['lentille','lentil'],'bean':['haricot','bean'],
 'cheese':['fromage','cheese','cheddar','emmental','parmesan'],'bun':['pain','bread','bun','crouton'],
 'tomato':['tomate','tomato','tomatoes'],'onion':['oignon','onion'],'pepper':['poivron','bell pepper','red pepper','yellow pepper'],
 'carrot':['carotte','carrot'],'cucumber':['concombre','cucumber'],'zucchini':['courgette','zucchini'],
 'broccoli':['brocoli','broccoli'],'potato':['pomme de terre','patate','potato','potatoes'],'quinoa':['quinoa'],
 'mushroom':['champignon','mushroom'],'pineapple':['ananas','pineapple'],'strawberry':['fraise','strawberry','strawberries'],
 'blueberry':['myrtille','blueberry','blueberries'],'berries':['baie','berries','berry','fruit rouge'],
 'banana':['banane','banana'],'melon':['melon','pasteque','watermelon'],'olive':['olive'],
 'cream':['creme','cream'],'oil':['huile','oil'],'garlic':['ail','garlic'],'salt':['sel','salt'],
 'sauce':['sauce','vinaigrette','dressing','mayonnaise'],'pizza':['pizza']}
PROTEINS={'chicken','beef','pork','sausage','salmon','fish','shrimp','bacon','egg','tofu'}
def concepts(text):return {key for key,aliases in ALIASES.items() if any(matches(text,a) for a in aliases)}
def http(base,path,payload=None,data=None,headers=None,timeout=240):
 headers=dict(headers or {})
 if payload is not None:data=json.dumps(payload).encode();headers['Content-Type']='application/json'
 req=urllib.request.Request(base+path,data=data,headers=headers)
 try:
  with urllib.request.urlopen(req,timeout=timeout) as response:return json.load(response)
 except urllib.error.HTTPError as error:raise RuntimeError('HTTP '+str(error.code)+': '+error.read().decode(errors='replace')) from error
class Capture:
 def __init__(self):self.current={};self.rows=[];self.lock=threading.Lock()
CAPTURE=Capture()
class Proxy(BaseHTTPRequestHandler):
 def log_message(self,*args):pass
 def do_POST(self):
  if self.headers.get('Transfer-Encoding','').lower()=='chunked':
   chunks=[]
   while True:
    size=int(self.rfile.readline().split(b';',1)[0].strip(),16)
    if size==0:
     while self.rfile.readline().strip():pass
     break
    chunks.append(self.rfile.read(size));self.rfile.read(2)
   raw=b''.join(chunks)
  else:raw=self.rfile.read(int(self.headers.get('Content-Length',0)))
  request=json.loads(raw);started=time.monotonic();status=200
  try:
   with urllib.request.urlopen(urllib.request.Request(OLLAMA+self.path,data=raw,headers={'Content-Type':'application/json'}),timeout=210) as response:body=response.read();status=response.status
  except urllib.error.HTTPError as error:body=error.read();status=error.code
  except Exception as error:body=json.dumps({'error':str(error)}).encode();status=502
  seconds=time.monotonic()-started
  try:answer=json.loads(body)
  except Exception:answer={'raw':body.decode(errors='replace')}
  clean=json.loads(raw);is_vision=False
  for message in clean.get('messages',[]):
   if message.get('images'):
    is_vision=True;message['images']=[{'sha256':hashlib.sha256(base64.b64decode(im)).hexdigest(),'bytes':len(base64.b64decode(im))} for im in message['images']]
  with CAPTURE.lock:CAPTURE.rows.append({**CAPTURE.current,'phase':'vision' if is_vision else 'selection','seconds':seconds,'status':status,'request':clean,'response':answer})
  self.send_response(status);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
def upload(base,case):
 path=ROOT/case['image'];boundary='ItadakiModels'+uuid.uuid4().hex;mime='image/jpeg' if path.is_absolute() and path.suffix!='.png' else 'image/png'
 # Nom neutre : aucun nom de plat ni référence transmis.
 data=(f'--{boundary}\r\nContent-Disposition: form-data; name="photo"; filename="photo.{"jpg" if mime=="image/jpeg" else "png"}"\r\nContent-Type: {mime}\r\n\r\n').encode()+path.read_bytes()+f'\r\n--{boundary}--\r\n'.encode()
 return http(base,'/api/meals',data=data,headers={'Content-Type':'multipart/form-data; boundary='+boundary})
def evaluate(case,response,trace):
 a=response['analyses'][-1];e=a['estimate'];observed=e.get('observations',[])
 corpus=e['dishName']+' '+' '.join(str(o.get('name',''))+' '+str(o.get('details','')) for o in observed)
 checks=[any(norm(term) in norm(corpus) for term in group) for group in case['coreGroups']]
 actual=set().union(*(concepts(o.get('name','')) for o in observed)) if observed else set()
 allowed=concepts(' '.join(i['name'] for i in case['ingredients']))
 if 'salmon' in allowed:allowed.add('fish')
 if 'pizza' in allowed:allowed.update({'cheese','tomato','bun','sauce','oil'})
 if case['id']=='06':allowed.update({'cheese','bun','sauce','oil','greens'})
 if case['id']=='08':allowed.update({'pepper','onion','tomato','greens','zucchini','cucumber'})
 allowed.update(case.get('visuallyAllowedConcepts',[]))
 if 'berries' in allowed:allowed.update({'strawberry','blueberry'})
 if 'chickpea' in allowed:allowed.add('bean')
 unknown=sorted(actual-allowed)
 count_issues=[]
 for o in observed:
  if o.get('count') is not None and concepts(o.get('name','')) & set(case['noCountKeys']):count_issues.append(o)
 expected_counts={}
 for key,expected in case.get('expectedCounts',{}).items():
  entries=[o for o in observed if key in concepts(o.get('name',''))];values=[o.get('count') for o in entries]
  predicted=sum(values) if values and all(isinstance(v,int) for v in values) else None
  expected_counts[key]={'expected':expected,'prediction':predicted,'correct':predicted==expected}
 count_applicable=bool(case['noCountKeys'] or case.get('expectedCounts'))
 count_ok=not count_issues and all(v['correct'] for v in expected_counts.values())
 vision=next((t for t in trace if t['phase']=='vision'),None)
 metrics={'coreHits':sum(checks),'coreTotal':len(checks),'allCore':all(checks),'coreChecks':checks,
  'observedConcepts':sorted(actual),'unsupportedConcepts':unknown,'unsupportedProteinConcepts':sorted(set(unknown)&PROTEINS),
  'impossibleCounts':count_issues,'expectedCounts':expected_counts,'countApplicable':count_applicable,'countCorrect':count_ok,
  'visionSeconds':vision['seconds'] if vision else None,'visionTokens':vision['response'].get('eval_count') if vision else None,
  'noInventedPortion':e.get('portionGrams') is None and all(p.get('estimatedGrams') is None for p in e['ingredients']),
  'resolved':bool(e.get('reference')),'dishName':e['dishName'],'observations':observed,'reference':e.get('reference')}
 if case.get('reference') and e.get('reference'):
  ref=e['reference'];keys=['energyKcal','proteinGrams','carbohydrateGrams','fatGrams'];pred=[a['calories'],e['proteinGrams'],e['carbohydrateGrams'],e['fatGrams']]
  if ref.get('components'):
   calculated=[0.,0.,0.,0.]
   for part in ref['components']:
    source=http(CURRENT_BASE,'/api/catalog/foods/'+part['foodId'],timeout=5)
    for i,k in enumerate(keys):calculated[i]+=source[k]*part['grams']/ref['preparedWeightGrams']
  else:
   source=http(CURRENT_BASE,'/api/catalog/foods/'+ref['id'],timeout=5);calculated=[source[k] for k in keys]
  metrics['sourceMatches']=all(abs(p-c)<1e-8 for p,c in zip(pred,calculated))
  original=case['reference'];reference=[original['caloriesKcal']*100/original['massGrams'],*[original[k]*100/original['massGrams'] for k in keys[1:]]]
  ok=[abs(p-r)<=max(20 if i==0 else 2,(.25 if i==0 else .30)*abs(r)) for i,(p,r) in enumerate(zip(pred,reference))]
  metrics.update(nutritionCorrect=all(ok),energyCorrect=ok[0],nutritionPrediction=dict(zip(keys,pred)),nutritionReference=dict(zip(keys,reference)))
 return metrics
def summarize(run):
 output=[]
 for model in run['models']:
  rows=[r for r in run['results'] if r['model']==model];valid=[r for r in rows if r.get('evaluation')];nutri=[r for r in valid if r['cohort']!='diagnostic'];metrics=[r['evaluation'] for r in nutri]
  hits=sum(e['coreHits'] for e in metrics);total=sum(e['coreTotal'] for e in metrics);recall=hits/total if total else 0
  supported=sum(not e['unsupportedProteinConcepts'] for e in metrics)/len(metrics) if metrics else 0
  counts=[r['evaluation'] for r in valid if r['evaluation']['countApplicable']];count_ratio=sum(e['countCorrect'] for e in counts)/len(counts) if counts else 0
  new=[r['evaluation'] for r in valid if r['cohort']=='new'];old=[r['evaluation'] for r in valid if r['cohort']=='development'];lat=[r['evaluation']['visionSeconds'] for r in valid if r['evaluation']['visionSeconds'] is not None]
  result={'model':model,'total':len(rows),'success':len(valid),'errors':len(rows)-len(valid),'coreHits':hits,'coreTotal':total,'coreRecall':recall,'allCoreImages':sum(e['allCore'] for e in metrics),'nutritionCases':len(nutri),
   'newCoreRecall':sum(e['coreHits'] for e in new)/sum(e['coreTotal'] for e in new) if new else None,'newAllCoreImages':sum(e['allCore'] for e in new),
   'unsupportedProteinCases':sum(bool(e['unsupportedProteinConcepts']) for e in metrics),'countCorrect':sum(e['countCorrect'] for e in counts),'countTrials':len(counts),'countIssues':sum(len(e['impossibleCounts']) for e in counts),
   'burgerCorrect':sum(all(v['correct'] for v in r['evaluation']['expectedCounts'].values()) for r in valid if r['cohort']=='diagnostic'),
   'medianVisionSeconds':statistics.median(lat) if lat else None,'medianRequestSeconds':statistics.median(r['seconds'] for r in valid) if valid else None,
   'resolved':sum(e['resolved'] for e in metrics),'nutritionCorrect':sum(e.get('nutritionCorrect',False) for e in metrics),'sourceIntegrity':all(e.get('sourceMatches',True) for e in metrics),'noInventedPortion':all(e['noInventedPortion'] for e in metrics),
   'selectionScore':70*recall+20*supported+10*count_ratio}
  result['eligible']=len(rows)==len(run['cases'])*run['repetitions'] and len(valid)/len(rows)>=.95 and result['sourceIntegrity'] and result['noInventedPortion']
  output.append(result)
 run['summary']=output
 eligible=[r for r in output if r['eligible']];eligible.sort(key=lambda r:(-r['selectionScore'],r['medianVisionSeconds']))
 run['provisionalWinner']=eligible[0]['model'] if eligible else None
 return output
def save(run,out):
 summarize(run);(out/'resultats.json').write_text(json.dumps(run,ensure_ascii=False,indent=2)+'\n')
 with (out/'comparaison.csv').open('w',newline='') as f:
  fields=['model','caseId','cohort','repetition','seconds','error','dishName','coreHits','coreTotal','allCore','unsupportedProteinConcepts','countCorrect','visionSeconds','resolved','nutritionCorrect']
  w=csv.DictWriter(f,fieldnames=fields);w.writeheader()
  for r in run['results']:w.writerow({k:json.dumps((r.get('evaluation',{}).get(k,r.get(k))),ensure_ascii=False) if isinstance(r.get('evaluation',{}).get(k,r.get(k)),(list,dict)) else r.get('evaluation',{}).get(k,r.get(k,'')) for k in fields})
def main():
 global CURRENT_BASE
 parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--output',type=Path,required=True);parser.add_argument('--models',nargs='+');parser.add_argument('--smoke',action='store_true');args=parser.parse_args()
 manifest_path=ROOT/'comparaison_modeles/manifest.json';manifest=json.loads(manifest_path.read_text());out=args.output.resolve();out.mkdir(parents=True,exist_ok=True)
 if (out/'resultats.json').exists():raise RuntimeError('Ce dossier contient déjà une exécution. Ne pas écraser les résultats.')
 models=args.models or manifest['models'];
 if args.smoke:manifest['cases']=manifest['cases'][:1];manifest['repetitions']=1;models=models[:1]
 jar=ROOT.parent/'itadaki/target/itadaki-1.0.0-SNAPSHOT.jar'
 for case in manifest['cases']:assert sha(ROOT/case['image'])==case['imageSha256']
 protocol={'createdAt':datetime.now(ZoneInfo('Europe/Paris')).isoformat(),'models':models,'repetitions':manifest['repetitions'],'manifestSha256':sha(manifest_path),'jarSha256':sha(jar),'runnerSha256':sha(__file__),'scoringNormalization':'Accents, ligature œ, pluriel interne pommes de terre/pomme de terre','caseOrder':[c['id'] for c in manifest['cases']],
  'parameters':{'temperature':0,'seed':42,'num_ctx':8192,'num_predict':1800},
  'selectionRule':'Au moins 95 % de succès techniques, intégrité des sources et absence de portions inventées. Score : 70 × rappel des groupes principaux (hors burger) + 20 × proportion des cas sans affirmation protéique non étayée + 10 × respect des comptages observables. À score égal : médiane vision plus rapide. Cohorte nouvelle séparée ; choix final relu manuellement.',
  'limits':'Petit corpus de sélection, pas une validation générale. Deux répétitions au même seed ne sont pas indépendantes. Les groupes sont des mentions lexicales ; les assertions non étayées nécessitent une relecture. Les composants des plats complexes peuvent ne pas être détaillés dans Nutrition5k. Aucun poids réel ni réponse attendue transmis au modèle.'}
 (out/'protocole.json').write_text(json.dumps(protocol,ensure_ascii=False,indent=2)+'\n');(out/'manifest.json').write_text(manifest_path.read_text())
 run={**protocol,'cases':manifest['cases'],'results':[],'modelMetadata':{}};save(run,out)
 proxy=ThreadingHTTPServer(('127.0.0.1',0),Proxy);threading.Thread(target=proxy.serve_forever,daemon=True).start();proxy_base='http://127.0.0.1:'+str(proxy.server_address[1])
 try:
  for model in models:
   info=next((m for m in http(OLLAMA,'/api/tags',timeout=5)['models'] if m['name']==model),None)
   if not info:raise RuntimeError('Modèle absent : '+model)
   run['modelMetadata'][model]=info
   for loaded in http(OLLAMA,'/api/ps',timeout=5).get('models',[]):
    if loaded['name'] in manifest['models']:http(OLLAMA,'/api/generate',{'model':loaded['name'],'keep_alive':0,'stream':False},timeout=30)
   print('CHARGEMENT',model,flush=True)
   warm=time.monotonic();http(OLLAMA,'/api/generate',{'model':model,'prompt':'Bonjour.','stream':False,'keep_alive':'20m','options':{'num_ctx':8192,'num_predict':1,'temperature':0,'seed':42}},timeout=180)
   run.setdefault('warmupSeconds',{})[model]=time.monotonic()-warm
   with socket.socket() as sock:sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
   CURRENT_BASE='http://127.0.0.1:'+str(port);tag=model.replace(':','_');folder=out/tag;(folder/'raw').mkdir(parents=True,exist_ok=True);app_log=(folder/'application.log').open('w')
   command=['java','-Xmx512m','-jar',str(jar),'--server.address=127.0.0.1',f'--server.port={port}',f'--spring.datasource.url=jdbc:h2:mem:models_{port};DB_CLOSE_DELAY=-1','--spring.jpa.hibernate.ddl-auto=create-drop','--spring.profiles.active=benchmark','--itadaki.ai.mode=ollama','--spring.ai.model.chat=ollama',f'--spring.ai.ollama.chat.options.model={model}',f'--spring.ai.ollama.base-url={proxy_base}','--spring.ai.ollama.chat.options.seed=42']
   process=subprocess.Popen(command,cwd=ROOT.parent/'itadaki',stdout=app_log,stderr=subprocess.STDOUT)
   try:
    deadline=time.monotonic()+60
    while True:
     if process.poll() is not None:raise RuntimeError('Application isolée arrêtée : '+str(folder/'application.log'))
     try:config=http(CURRENT_BASE,'/api/config',timeout=2);break
     except (urllib.error.URLError,TimeoutError):
      if time.monotonic()>deadline:raise RuntimeError('Démarrage Spring Boot trop long')
      time.sleep(.3)
    assert config['mode']=='ollama' and config['model']==model and config['nutritionBasis']=='PER_100G';run.setdefault('configurations',{})[model]=config
    for repetition in range(1,manifest['repetitions']+1):
     for case in manifest['cases']:
      result={'model':model,'caseId':case['id'],'cohort':case['cohort'],'repetition':repetition};CAPTURE.current={k:result[k] for k in ['model','caseId','repetition']};start_trace=len(CAPTURE.rows);started=time.monotonic()
      print(model,'rep',repetition,'photo',case['id'],'analyse…',flush=True)
      try:
       response=upload(CURRENT_BASE,case);trace=CAPTURE.rows[start_trace:]
       (folder/'raw'/f'{case["id"]}_{repetition}.json').write_text(json.dumps(response,ensure_ascii=False,indent=2)+'\n')
       for t in trace:
        if t['phase']=='vision':
         request=t['request'];assert request['messages'][-1]['images'][0]['sha256']==case['imageSha256']
         contract={'system':request['messages'][0]['content'],'question':request['messages'][-1]['content'],'format':request['format'],'options':request['options']}
         contract_hash=hashlib.sha256(json.dumps(contract,sort_keys=True,ensure_ascii=False).encode()).hexdigest()
         if 'promptContractSha256' not in run:run['promptContractSha256']=contract_hash
         assert run['promptContractSha256']==contract_hash,'Contrat/prompt différents entre les modèles : comparaison refusée'
       result['evaluation']=evaluate(case,response,trace);e=result['evaluation'];
       if model not in run.setdefault('runtimeMemory',{}):run['runtimeMemory'][model]=http(OLLAMA,'/api/ps',timeout=5)
       print(' ->',e['dishName'],f'core={e["coreHits"]}/{e["coreTotal"]}',f'risques={e["unsupportedProteinConcepts"]}',f'comptage={e["countCorrect"]}',f'vision={e["visionSeconds"]:.1f}s',flush=True)
      except Exception as error:result['error']=str(error);trace=CAPTURE.rows[start_trace:];print(' ERREUR',str(error),flush=True)
      result['seconds']=round(time.monotonic()-started,3);result['trace']=trace;run['results'].append(result);save(run,out)
   finally:
    process.terminate()
    try:process.wait(timeout=15)
    except subprocess.TimeoutExpired:process.kill();process.wait(timeout=5)
    app_log.close()
   print('BILAN',json.dumps(next(s for s in run['summary'] if s['model']==model),ensure_ascii=False),flush=True)
 finally:proxy.shutdown();proxy.server_close();save(run,out)
 print('COMPARAISON TERMINÉE',run['provisionalWinner'],str(out/'resultats.json'),flush=True)
if __name__=='__main__':main()
