#!/usr/bin/env python3
"""Validation réelle du rendu : JAR Spring AI + Ollama, H2 mémoire, aucune écriture dans le journal personnel."""
import argparse, hashlib, json, os, shutil, socket, subprocess, time, urllib.request
from datetime import datetime
from decimal import Decimal, ROUND_HALF_UP
from pathlib import Path
from zoneinfo import ZoneInfo
from benchmark import http_json, infer_photo, sha256, ROOT

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path)
    args=parser.parse_args()
    model=os.environ.get('OLLAMA_MODEL','qwen3-vl:4b-instruct')
    ollama=os.environ.get('OLLAMA_BASE_URL','http://localhost:11434')
    now=datetime.now(ZoneInfo('Europe/Paris'))
    out=(args.output or ROOT/'resultats'/(now.strftime('%Y-%m-%d_%H%M%S')+'_rendu')).resolve()
    if out.exists() and any(out.iterdir()):raise RuntimeError('Utiliser un nouveau dossier de résultat.')
    (out/'raw').mkdir(parents=True,exist_ok=True)
    info=next((m for m in http_json(ollama,'/api/tags',timeout=5)['models'] if m['name']==model),None)
    if not info:raise RuntimeError('Modèle absent : démarrer Ollama et installer '+model)
    project=ROOT.parent/'itadaki';jar=project/'target/itadaki-1.0.0-SNAPSHOT.jar'
    artifacts=Path('/private/tmp/itadaki-api-artifacts');artifacts.mkdir(exist_ok=True)
    pinned=artifacts/(sha256(jar)+'.jar')
    if not pinned.exists():shutil.copy2(jar,pinned)
    jar=pinned
    manifest=json.loads((ROOT/'comparaison_modeles/manifest.json').read_text())
    cases={c['id']:c for c in manifest['cases']}
    for key in ['05','06','07','10']:
        if sha256(ROOT/cases[key]['image'])!=cases[key]['imageSha256']:raise RuntimeError('Photo modifiée : '+key)
    run={'createdAt':now.isoformat(),'kind':'REAL_OLLAMA_WITH_SPRING_AI','model':info,'jarSha256':sha256(jar),
         'manifestSha256':sha256(ROOT/'comparaison_modeles/manifest.json'),'runnerSha256':sha256(Path(__file__)),'checks':[],'photos':[],
         'limits':['Corpus ciblé connu ; les deux passages au même seed ne sont pas indépendants.',
                   'Validation de cohérence et de calcul, sans preuve de justesse générale des identifications.']}
    def save(): (out/'resultats.json').write_text(json.dumps(run,ensure_ascii=False,indent=2)+'\n')
    def check(name,condition,details=None):
        run['checks'].append({'name':name,'passed':bool(condition),'details':details});save()
        print(('OK ' if condition else 'ÉCHEC ')+name,flush=True)
        if not condition:raise AssertionError(name)
    def record(name,value):
        (out/'raw'/(name+'.json')).write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n');return value
    def live_digest():
        try:return hashlib.sha256(json.dumps(http_json('http://localhost:8080','/api/meals',timeout=5),sort_keys=True).encode()).hexdigest()
        except Exception:return None
    before=live_digest();run['personalJournalBeforeSha256']=before
    with socket.socket() as sock:sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
    base=f'http://127.0.0.1:{port}';run['isolatedBaseUrl']=base
    command=['java','-jar',str(jar),'--server.address=127.0.0.1',f'--server.port={port}',
        '--spring.datasource.url=jdbc:h2:mem:rendu;DB_CLOSE_DELAY=-1','--spring.jpa.hibernate.ddl-auto=create-drop',
        '--spring.profiles.active=validation','--itadaki.ai.mode=ollama','--spring.ai.model.chat=ollama',
        f'--spring.ai.ollama.chat.options.model={model}',f'--spring.ai.ollama.base-url={ollama}']
    log=(out/'application.log').open('w');process=subprocess.Popen(command,cwd=project,stdout=log,stderr=subprocess.STDOUT)
    def patch(path,payload):
        request=urllib.request.Request(base+path,data=json.dumps(payload).encode(),method='PATCH',headers={'Content-Type':'application/json'})
        with urllib.request.urlopen(request,timeout=30) as response:return json.load(response)
    def stats():return http_json(base,'/api/statistics',timeout=5)
    def rounded(n):return float(Decimal(str(n)).quantize(Decimal('.1'),rounding=ROUND_HALF_UP))
    try:
        deadline=time.monotonic()+50
        while time.monotonic()<deadline:
            if process.poll() is not None:raise RuntimeError('JAR arrêté : voir application.log')
            try:
                config=http_json(base,'/api/config',timeout=2);break
            except (OSError,RuntimeError):time.sleep(.4)
        else:raise RuntimeError('Démarrage trop long')
        run['configuration']=config
        check('Vraie configuration Ollama',config['mode']=='ollama' and config['model']==model)
        check('Base isolée initialement vide',http_json(base,'/api/meals')['totalElements']==0)
        for case_id in ['06','10','06','10','07','05']:
            attempt=1+sum(x['caseId']==case_id for x in run['photos']);name=f'{case_id}_{attempt}'
            print('Analyse réelle photo '+name+'…',flush=True);start=time.monotonic()
            response=record(name,infer_photo(base,cases[case_id]));a=response['analyses'][-1];e=a['estimate']
            run['photos'].append({'caseId':case_id,'attempt':attempt,'seconds':round(time.monotonic()-start,3),
                'dishName':e['dishName'],'reference':e.get('reference'),'observations':e['observations']})
            check(name+' : vraie analyse sans portion inventée',a['source']=='OLLAMA' and e['basis']=='PER_100G' and e['portionGrams'] is None
                and all(x['estimatedGrams'] is None for x in e['ingredients']))
            if case_id in ['06','10','07']:
                check(name+' : précision plutôt que mauvaise association',e['reference'] is None
                    and all(e[k] is None for k in ['energyKcal','proteinGrams','carbohydrateGrams','fatGrams']) and a['portionCalories'] is None,e['explanation'])
            else:nominal=response
        a=nominal['analyses'][-1];e=a['estimate'];meal_id=nominal['id'];path='/api/meals/'+str(meal_id)
        check('Contrôle positif : référence cohérente des œufs',e.get('reference') is not None and e['reference']['id']=='ciqual:2025:22502')
        source=http_json(base,'/api/catalog/foods/'+e['reference']['id'])
        keys=['energyKcal','proteinGrams','carbohydrateGrams','fatGrams']
        check('Nutriments identiques à la fiche consultée',all(e[k]==source[k] for k in keys))
        with urllib.request.urlopen(base+nominal['photoUrl'],timeout=5) as response:photo=response.read()
        check('Photo restituée sans modification',hashlib.sha256(photo).hexdigest()==sha256(ROOT/cases['05']['image']))
        check('Sans portion : aucun repas comptabilisé',stats()['countedMeals']==0)
        for grams in [150,200]:
            value=record('portion-'+str(grams),patch(path+'/portion',{'grams':grams}));latest=value['analyses'][-1]
            totals=record('statistics-'+str(grams),stats())
            check(str(grams)+' g : kcal de portion et densité distinctes',latest['calories']==167 and latest['portionCalories']==rounded(167*grams/100))
            expected={k:rounded(source[k]*grams/100) for k in keys}
            check(str(grams)+' g : calories et macros du suivi sans double comptage',totals['countedMeals']==1
                and totals['calories']==expected['energyKcal'] and all(totals[k]==expected[k] for k in keys[1:]),totals)
        feedback={'message':'Ce sont des œufs brouillés. Vérifie cette identification.'}
        record('feedback-request',feedback)
        corrected=record('correction-reelle',http_json(base,path+'/analyses',payload=feedback));last=corrected['analyses'][-1];e=last['estimate']
        check('Correction réelle et poids déclaré préservé',last['source']=='OLLAMA' and e['portionGrams']==200 and len(corrected['analyses'])==4)
        totals=record('statistics-apres-correction',stats())
        if e['reference'] is None:
            check('Correction non résolue exclue du suivi',totals['countedMeals']==0 and totals['calories']==0)
            corrected=record('reference-confirmee-utilisateur',patch(path+'/reference',{'referenceId':'ciqual:2025:22502'}))
        else:
            check('Correction : référence cohérente conservée',e['reference']['id']=='ciqual:2025:22502' and totals['calories']==334)
        cleared=record('portion-retiree',patch(path+'/portion',{'grams':None}));totals=record('statistics-finales',stats())
        check('Retrait de portion exclut le repas du suivi',cleared['analyses'][-1]['portionCalories'] is None and totals['countedMeals']==0 and totals['calories']==0)
        history=record('historique-final',http_json(base,path))
        check('Historique conserve les portions précédentes',history['analyses'][1]['portionCalories']==250.5 and history['analyses'][2]['portionCalories']==334)
        check('Pas de sauvegarde automatique de recette',http_json(base,'/api/catalog/recipes')==[])
        after=live_digest();run['personalJournalAfterSha256']=after
        if before is not None:
            check('Journal personnel inchangé',before==after)
        else:
            run['personalJournalCheck']='Non contrôlé : aucune instance personnelle disponible sur 8080 avant le test.'
        run['passed']=True
    except BaseException as error:
        run['passed']=False;run['error']=str(error);raise
    finally:
        save();process.terminate()
        try:process.wait(timeout=12)
        except subprocess.TimeoutExpired:process.kill();process.wait(timeout=5)
        log.close()
    print('Validation réelle terminée : '+str(out/'resultats.json'),flush=True)
    return 0
if __name__=='__main__':raise SystemExit(main())
