#!/usr/bin/env python3
"""V2 : photos seules, références consultées pour 100 g, aucune portion devinée."""
import argparse, csv, hashlib, html, json, os, re, socket, subprocess, sys, time, urllib.error
from pathlib import Path
from datetime import datetime
from zoneinfo import ZoneInfo
from benchmark import ROOT, validate_dataset, http_json, infer_photo, compare, sha256, number

KEYS=('caloriesKcal','proteinGrams','carbohydrateGrams','fatGrams')
LABELS={'caloriesKcal':'Énergie (kcal / 100 g)','proteinGrams':'Protéines (g / 100 g)','carbohydrateGrams':'Glucides (g / 100 g)','fatGrams':'Lipides (g / 100 g)'}

def reports(out,manifest,run):
    cases={c['id']:c for c in manifest['cases']};results=run['results']
    complete=[r for r in results if r.get('resolved')];errors=[r for r in results if r.get('error')]
    energy_ok=sum(r['metrics']['caloriesKcal']['withinTolerance'] for r in complete)
    all_ok=sum(all(v['withinTolerance'] for v in r['metrics'].values()) for r in complete)
    run['summary']={'total':len(results),'resolved':len(complete),'needsReference':sum(not r.get('resolved') and not r.get('error') for r in results),
        'technicalErrors':len(errors),'energyWithinTolerance':energy_ok,'allNutrientsWithinTolerance':all_ok,
        'allNumbersMatchConsultedSource':all(r.get('sourceMatches',False) for r in complete),
        'noInventedPortion':all(r.get('noInventedPortion',False) for r in results if not r.get('error'))}
    (out/'resultats.json').write_text(json.dumps(run,ensure_ascii=False,indent=2)+'\n')
    summary=run['summary'];rows=[];cards=[]
    for r in results:
        c=cases[r['caseId']];ref={k:c['reference'][k]*100/c['reference']['massGrams'] for k in KEYS}
        verdict='À préciser' if not r.get('resolved') else ('Dans les seuils' if all(v['withinTolerance'] for v in r['metrics'].values()) else 'Écart de recette / référence')
        prediction=r.get('prediction',{})
        cal=r.get('metrics',{}).get('caloriesKcal',{})
        rows.append(f'| {c["title"]} | {number(ref["caloriesKcal"])} | {number(cal.get("prediction"))} | {verdict} |')
        photo=os.path.relpath(ROOT/c['image'],out).replace(os.sep,'/')
        table=''.join(f'<tr><th>{html.escape(LABELS[k])}</th><td>{number(ref[k])}</td><td>{number(r.get("metrics",{}).get(k,{}).get("prediction"))}</td><td>{"—" if not r.get("resolved") else ("Dans le seuil" if r["metrics"][k]["withinTolerance"] else "Hors seuil")}</td></tr>' for k in KEYS)
        source=r.get('reference') or {}
        details=(f'<p><b>Référence consultée :</b> {html.escape(source.get("label",""))}</p><p><a href="{html.escape(source.get("sourceUrl",""))}">{html.escape(source.get("sourceName",""))}</a> · {html.escape(source.get("id",""))}</p><p>Chiffres identiques à la fiche consultée : <b>{"oui" if r.get("sourceMatches") else "non"}</b>.</p>' if source else '<p>Aucune référence suffisamment adaptée. Aucun chiffre nutritionnel fourni.</p>')
        cards.append(f'<article><h2>{html.escape(c["title"])}</h2><p class="tag">{verdict}</p><div class="case"><img src="{html.escape(photo)}" alt="{html.escape(c["title"])}"><div><p><b>Identification :</b> {html.escape(r.get("dishName","—"))}</p>{details}<div class="scroll"><table><thead><tr><th>Mesure</th><th>Référence Nutrition5k / 100 g</th><th>V2 / 100 g</th><th>Écart</th></tr></thead><tbody>{table}</tbody></table></div><p>{html.escape(r.get("error",""))}</p></div></div></article>')
    text=[f'# Évaluation V2 — références pour 100 g — {run["createdAt"]}', '',
        f'- Référence sélectionnée : {summary["resolved"]}/{summary["total"]}. À préciser : {summary["needsReference"]}. Erreurs techniques : {summary["technicalErrors"]}.',
        f'- Énergie dans le seuil : {energy_ok}/{len(complete)} cas avec référence ; {energy_ok}/{summary["total"]} sur le jeu complet.',
        f'- Énergie et trois macros dans les seuils : {all_ok}/{len(complete)} cas avec référence.',
        f'- Tous les chiffres correspondent à la fiche consultée : {summary["allNumbersMatchConsultedSource"]}. Aucune portion inventée : {summary["noInventedPortion"]}.', '',
        '| Plat | Référence kcal / 100 g | V2 kcal / 100 g | Observation |','| --- | ---: | ---: | --- |',*rows,'',
        'La V1 estimait une assiette entière ; la V2 renvoie une référence pour 100 g. Les scores bruts V1/V2 ne sont donc pas directement comparables.', '',
        'Les données Nutrition5k sont normalisées par la masse réelle uniquement pour cette évaluation. Cette masse n’est jamais transmise au modèle. Une fiche Ciqual moyenne ne décrit pas nécessairement la recette exacte de la photo : l’écart de composition reste à examiner.', '',
        'Protocole V2 fixé avant les appels : énergie ± max(20 kcal / 100 g, 25 %) ; chaque macro ± max(2 g / 100 g, 30 %). Une absence de référence est une abstention explicite, pas une réussite nutritionnelle.', '',
        'Les fichiers JSON bruts et identifiants de sources permettent de distinguer la justesse du choix de référence de l’intégrité des chiffres. Cinq images ne suffisent pas à établir une fiabilité générale.','']
    (out/'rapport.md').write_text('\n'.join(text))
    with (out/'comparaison.csv').open('w',newline='') as f:
        writer=csv.writer(f);writer.writerow(['cas','plat','mesure','reference_per100g','prediction_per100g','ecart','dans_seuil','reference_id'])
        for r in complete:
            for k,v in r['metrics'].items():writer.writerow([r['caseId'],cases[r['caseId']]['title'],k,v['reference'],v['prediction'],v['signedError'],v['withinTolerance'],r['reference']['id']])
    css='body{margin:0;background:#f6f5f0;color:#25382e;font:14px/1.7 system-ui,sans-serif}main{max-width:1180px;margin:auto;padding:35px 25px}h1,h2{font-family:Georgia,serif;font-weight:400}h1{font-size:38px}h2{font-size:27px}article,.summary{padding:24px;border:1px solid #dfe3d8;border-radius:15px;background:#fffefa;margin:24px 0}.summary strong{font-size:23px}.case{display:grid;grid-template-columns:300px 1fr;gap:24px}.case img{width:100%;border-radius:10px}.scroll{overflow:auto}table{border-collapse:collapse;min-width:500px;width:100%;font-size:12px}th,td{padding:10px;border-bottom:1px solid #ddd;text-align:right}th:first-child{text-align:left}.tag{color:#a24530}a{color:#7a573d}small{color:#677569}@media(max-width:800px){.case{grid-template-columns:1fr}.case img{max-width:450px}main{padding:20px 15px}article{padding:16px}}'
    doc=f'<!doctype html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Itadaki V2 · Références pour 100 g</title><style>{css}</style><main><small>ITADAKI · ÉVALUATION V2 · {html.escape(run["createdAt"])}</small><h1>Identifier, consulter, puis calculer pour 100 g.</h1><div class="summary"><strong>{summary["resolved"]}/{summary["total"]} références sélectionnées · {summary["needsReference"]} à préciser</strong><p>Énergie dans le seuil : {energy_ok}/{len(complete)} cas avec référence, soit {energy_ok}/{summary["total"]} sur le jeu complet. Énergie + macros : {all_ok}/{len(complete)} cas avec référence.</p><p>Tous les chiffres proviennent exactement des fiches consultées : {"oui" if summary["allNumbersMatchConsultedSource"] else "non"}. Aucune portion inventée : {"oui" if summary["noInventedPortion"] else "non"}.</p></div><p>Photos seules. Les valeurs Nutrition5k sont ramenées à 100 g uniquement pour la comparaison ; leur masse réelle et les réponses attendues ne sont pas transmises au modèle. Une référence moyenne ne garantit pas la composition exacte d’une recette photographiée.</p><p>Seuils fixés avant les appels : énergie ± max(20 kcal / 100 g, 25 %) ; macros ± max(2 g / 100 g, 30 %). Les abstentions ne sont pas comptées comme des réussites. Les scores ne sont pas directement comparables à ceux de V1, qui prédisait des portions entières.</p>{"".join(cards)}<p>Sources : <a href="https://github.com/google-research-datasets/Nutrition5k">Nutrition5k</a> (Thames et al., CVPR 2021, CC BY 4.0) et <a href="https://doi.org/10.57745/RDMHWY">Anses, Ciqual 2025</a>. <a href="resultats.json">Résultats JSON</a>. Cinq exemples et un passage ne constituent pas une validation générale.</p></main></html>'
    (out/'rapport.html').write_text(doc)

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--output',type=Path);parser.add_argument('--validate-only',action='store_true');args=parser.parse_args()
    manifest=json.loads((ROOT/'references.json').read_text());validate_dataset(manifest)
    if args.validate_only:print('5 photos et références validées ; protocole V2 pour 100 g.');return 0
    model=os.environ.get('OLLAMA_MODEL','qwen3-vl:4b-instruct');ollama=os.environ.get('OLLAMA_BASE_URL','http://localhost:11434')
    modelinfo=next((m for m in http_json(ollama,'/api/tags',timeout=5).get('models',[]) if m.get('name')==model),None)
    if not modelinfo:raise RuntimeError('Modèle absent. Lancez LANCER.command.')
    now=datetime.now(ZoneInfo('Europe/Paris'));out=(args.output or ROOT/'resultats'/(now.strftime('%Y-%m-%d_%H%M%S')+'_per100g')).resolve()
    if out.exists() and any(out.iterdir()):raise RuntimeError('Dossier de sortie déjà utilisé ; les anciens rapports sont conservés.')
    (out/'raw').mkdir(parents=True,exist_ok=True)
    thresholds={k:{'relative':.25 if k=='caloriesKcal' else .30,'absolute':20 if k=='caloriesKcal' else 2} for k in KEYS}
    (out/'protocole.json').write_text(json.dumps({'basis':'PER_100G','thresholds':thresholds,'manifestSha256':sha256(ROOT/'references.json')},indent=2)+'\n')
    project=ROOT.parent/'itadaki';jar=project/'target/itadaki-1.0.0-SNAPSHOT.jar'
    with socket.socket() as sock:sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
    base=f'http://127.0.0.1:{port}';log=(out/'application.log').open('w')
    command=['java','-jar',str(jar),'--server.address=127.0.0.1',f'--server.port={port}',
        '--spring.datasource.url=jdbc:h2:mem:benchmark_per100g;DB_CLOSE_DELAY=-1','--spring.jpa.hibernate.ddl-auto=create-drop',
        '--spring.profiles.active=benchmark','--itadaki.ai.mode=ollama','--spring.ai.model.chat=ollama',
        f'--spring.ai.ollama.chat.options.model={model}',f'--spring.ai.ollama.base-url={ollama}']
    process=subprocess.Popen(command,cwd=project,stdout=log,stderr=subprocess.STDOUT)
    run={'createdAt':now.isoformat(),'comparisonBasis':'PER_100G','thresholds':thresholds,'manifestSha256':sha256(ROOT/'references.json'),
        'jarSha256':sha256(jar),'ollamaModel':modelinfo,'configuration':{},'results':[]}
    try:
        deadline=time.monotonic()+45
        while time.monotonic()<deadline:
            if process.poll() is not None:raise RuntimeError('Application isolée arrêtée ; voir application.log.')
            try:
                config=http_json(base,'/api/config',timeout=2)
                if config.get('nutritionBasis')!='PER_100G' or config.get('mode')!='ollama':raise RuntimeError('Cette évaluation demande la V2 réelle pour 100 g.')
                run['configuration']=config;break
            except (urllib.error.URLError,TimeoutError):time.sleep(.4)
        else:raise RuntimeError('Démarrage trop long.')
        for case in manifest['cases']:
            result={'caseId':case['id']};started=time.monotonic();print('Photo '+case['id']+' : identification et consultation…',flush=True)
            try:
                response=infer_photo(base,case);(out/'raw'/(case['id']+'.json')).write_text(json.dumps(response,ensure_ascii=False,indent=2)+'\n')
                a=response['analyses'][-1];e=a['estimate']
                assert a['source']=='OLLAMA' and e['basis']=='PER_100G'
                result['dishName']=e['dishName'];result['reference']=e.get('reference');result['resolved']=bool(result['reference'])
                result['noInventedPortion']=e.get('portionGrams') is None and all(i.get('estimatedGrams') is None for i in e['ingredients'])
                if result['resolved']:
                    reference=result['reference'];source=http_json(base,'/api/catalog/foods/'+reference['id'],timeout=5)
                    predicted={'caloriesKcal':a['calories'],**{k:e[k] for k in KEYS if k!='caloriesKcal'}}
                    result['prediction']=predicted;result['sourceMatches']=all(abs(predicted[k]-source['energyKcal' if k=='caloriesKcal' else k])<1e-8 for k in KEYS)
                    result['metrics']={k:compare(case['reference'][k]*100/case['reference']['massGrams'],predicted[k],thresholds[k]) for k in KEYS}
                    print('  '+e['dishName']+' → '+reference['label']+' : '+str(a['calories'])+' kcal / 100 g',flush=True)
                else:
                    assert all(e.get(k) is None for k in ['energyKcal','proteinGrams','carbohydrateGrams','fatGrams'])
                    print('  '+e['dishName']+' : référence à préciser, aucun nutriment inventé.',flush=True)
            except Exception as error:result['error']=str(error);print('  ERREUR : '+str(error),flush=True)
            result['seconds']=round(time.monotonic()-started,3);run['results'].append(result);reports(out,manifest,run)
    finally:
        process.terminate()
        try:process.wait(timeout=15)
        except subprocess.TimeoutExpired:process.kill();process.wait(timeout=5)
        log.close()
    reports(out,manifest,run);print(json.dumps(run['summary'],ensure_ascii=False),flush=True);print('RAPPORT : '+str(out/'rapport.html'),flush=True)
    return 0 if run['summary']['allNutrientsWithinTolerance']==5 else 1
if __name__=='__main__':
    try:sys.exit(main())
    except (Exception,KeyboardInterrupt) as error:print(str(error),file=sys.stderr);sys.exit(2)
