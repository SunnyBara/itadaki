#!/usr/bin/env python3
"""Évaluation aveugle : photos seules -> API Itadaki isolée -> références figées.
Python 3.10+ standard library ; Java 21 et Ollama nécessaires pour l'inférence.
"""
from __future__ import annotations
import argparse, csv, hashlib, html, json, math, os, re, socket, statistics
import subprocess, sys, time, unicodedata, urllib.error, urllib.request, uuid
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

ROOT = Path(__file__).resolve().parent
METRICS = {'caloriesKcal': ('Énergie publiée', 'kcal'), 'proteinGrams': ('Protéines', 'g'),
           'carbohydrateGrams': ('Glucides', 'g'), 'fatGrams': ('Lipides', 'g'), 'massGrams': ('Masse totale', 'g')}
NUTRITION = tuple(k for k in METRICS if k != 'massGrams')

def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()

def normalize(text):
    text = str(text).lower().replace('œ', 'oe')
    return ''.join(c for c in unicodedata.normalize('NFKD', text) if not unicodedata.combining(c))

def compare(expected, actual, threshold):
    if not math.isfinite(actual) or actual < 0:
        raise ValueError('Valeur prédite non finie ou négative.')
    error = actual - expected
    tolerance = max(threshold['absolute'], threshold['relative'] * abs(expected))
    return {'reference': expected, 'prediction': actual, 'signedError': error,
            'absoluteError': abs(error), 'relativeErrorPercent': 100 * abs(error) / abs(expected) if expected else None,
            'tolerance': tolerance, 'withinTolerance': abs(error) <= tolerance}

def validate_dataset(manifest):
    assert manifest['schemaVersion'] == 1
    assert len(manifest['cases']) >= 5
    assert len({c['sourceDishId'] for c in manifest['cases']}) == len(manifest['cases'])
    split = set((ROOT / 'sources/rgb_test_ids.txt').read_text().splitlines())
    original = {r['id']: r for r in json.loads((ROOT / 'sources/annotations_originales.json').read_text())}
    for case in manifest['cases']:
        assert case['sourceDishId'] in split, case['id']
        image = (ROOT / case['image']).resolve()
        assert image.is_relative_to(ROOT)
        assert image.read_bytes().startswith(b'\x89PNG\r\n\x1a\n')
        assert sha256(image) == case['imageSha256'], case['id']
        raw = original[case['sourceDishId']]['rawColumns']
        for key, index in [('caloriesKcal', 1), ('massGrams', 2), ('fatGrams', 3), ('carbohydrateGrams', 4), ('proteinGrams', 5)]:
            value = case['reference'][key]
            assert value == float(raw[index]) and math.isfinite(value) and value >= 0
        for key in METRICS:
            total = sum(i[key] for i in case['ingredients'])
            assert abs(total - case['reference'][key]) <= max(2, 0.01 * case['reference'][key]), (case['id'], key)
        ref = case['reference']
        assert abs(ref['caloriesFromMacrosKcal'] - (4*ref['proteinGrams'] + 4*ref['carbohydrateGrams'] + 9*ref['fatGrams'])) < 0.001
    # Vérifie aussi le comportement du score près de zéro (les glucides du poulet, par exemple).
    assert compare(0, 4, {'absolute': 5, 'relative': .3})['withinTolerance']
    assert compare(0, 4, {'absolute': 5, 'relative': .3})['relativeErrorPercent'] is None
    assert not compare(100, 126, {'absolute': 5, 'relative': .25})['withinTolerance']

def http_json(base, path, *, payload=None, data=None, headers=None, timeout=240):
    headers = dict(headers or {})
    if payload is not None:
        data = json.dumps(payload).encode()
        headers['Content-Type'] = 'application/json'
    request = urllib.request.Request(base + path, data=data, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        body = error.read().decode('utf-8', errors='replace')
        raise RuntimeError(f'HTTP {error.code}: {body}') from error

def infer_photo(base, case):
    # Aucun nom de plat, ingrédient, poids, chiffre attendu ou remarque n'est transmis.
    # Le nom de fichier envoyé est également neutre.
    boundary = 'ItadakiBenchmark' + uuid.uuid4().hex
    image = (ROOT / case['image']).read_bytes()
    prefix = (f'--{boundary}\r\nContent-Disposition: form-data; name="photo"; filename="photo.png"\r\n'
              'Content-Type: image/png\r\n\r\n').encode()
    body = prefix + image + f'\r\n--{boundary}--\r\n'.encode()
    return http_json(base, '/api/meals', data=body,
                     headers={'Content-Type': 'multipart/form-data; boundary=' + boundary})

def evaluate(case, response, thresholds):
    analysis = response['analyses'][-1]
    if analysis['source'] != 'OLLAMA':
        raise ValueError('Résultat non issu du modèle réel : évaluation refusée.')
    estimate = analysis['estimate']
    values = {key: float(estimate[key]) for key in NUTRITION if key != 'caloriesKcal'}
    values['caloriesKcal'] = float(analysis['calories'])
    values['massGrams'] = sum(float(i['estimatedGrams']) for i in estimate['ingredients'])
    comparisons = {key: compare(case['reference'][key], values[key], thresholds[key]) for key in METRICS}
    corpus = normalize(estimate['dishName'] + ' ' + ' '.join(i['name'] for i in estimate['ingredients']))
    keyword_checks = [{'alternatives': group, 'found': any(normalize(word) in corpus for word in group)}
                      for group in case['recognitionKeywordGroups']]
    return {'predictedDishName': estimate['dishName'], 'confidencePercent': estimate['confidencePercent'],
            'predictedIngredients': estimate['ingredients'], 'explanation': estimate['explanation'],
            'metrics': comparisons, 'recognitionKeywordChecks': keyword_checks,
            'recognitionKeywordsFound': all(g['found'] for g in keyword_checks),
            'nutritionWithinTolerance': all(comparisons[k]['withinTolerance'] for k in NUTRITION),
            'caloriesAgainstReferenceMacroFormula': compare(case['reference']['caloriesFromMacrosKcal'], values['caloriesKcal'], thresholds['caloriesKcal'])}

def aggregate(results):
    successful = [r for r in results if 'evaluation' in r]
    summary = {'total': len(results), 'completed': len(successful), 'technicalErrors': len(results)-len(successful),
               'nutritionWithinTolerance': sum(r['evaluation']['nutritionWithinTolerance'] for r in successful),
               'recognitionKeywordsFound': sum(r['evaluation']['recognitionKeywordsFound'] for r in successful), 'metrics': {}}
    for key in METRICS:
        rows = [r['evaluation']['metrics'][key] for r in successful]
        denominator = sum(x['reference'] for x in rows)
        summary['metrics'][key] = {'withinTolerance': sum(x['withinTolerance'] for x in rows),
            'mae': statistics.mean(x['absoluteError'] for x in rows) if rows else None,
            'wapePercent': 100 * sum(x['absoluteError'] for x in rows) / denominator if denominator else None}
    return summary

def number(value, digits=1):
    return '—' if value is None else f'{value:.{digits}f}'.replace('.', ',')

def make_reports(out, manifest, run):
    summary = run['summary']; cases = {c['id']: c for c in manifest['cases']}
    (out / 'resultats.json').write_text(json.dumps(run, ensure_ascii=False, indent=2) + '\n')
    with (out / 'comparaison.csv').open('w', newline='') as f:
        writer = csv.writer(f)
        writer.writerow(['cas', 'repetition', 'plat_reference', 'nom_predit', 'mesure', 'reference', 'prediction', 'erreur_signee', 'erreur_absolue', 'erreur_pct', 'tolerance', 'dans_tolerance'])
        for result in run['results']:
            if 'evaluation' not in result: continue
            for key, values in result['evaluation']['metrics'].items():
                writer.writerow([result['caseId'], result['repeat'], cases[result['caseId']]['title'], result['evaluation']['predictedDishName'], key,
                                 *[values[k] for k in ['reference','prediction','signedError','absoluteError','relativeErrorPercent','tolerance','withinTolerance']]])
    energy = summary['metrics']['caloriesKcal']; all_ok = summary['nutritionWithinTolerance'] == summary['total']
    conclusion = ('Aucun écart hors seuil observé sur ces cinq photos. Cela ne démontre pas une fiabilité générale.' if all_ok else
                  'Des écarts importants sont observés. On ne peut pas considérer les estimations nutritionnelles du modèle comme fiables sur ce jeu de test.')
    lines = [f'# Test réel Itadaki — {run["createdAt"]}', '', f'Modèle : **{run["configuration"]["model"]}**. Photos seules, sans indication du plat ni des quantités attendues.', '',
             f'- Appels terminés : **{summary["completed"]}/{summary["total"]}** ; erreurs techniques : **{summary["technicalErrors"]}**.',
             f'- Énergie dans la tolérance : **{energy["withinTolerance"]}/{summary["total"]}**.',
             f'- Énergie + trois macronutriments simultanément dans les seuils : **{summary["nutritionWithinTolerance"]}/{summary["total"]}**.',
             f'- Indices de reconnaissance présents : **{summary["recognitionKeywordsFound"]}/{summary["total"]}** (heuristique à relire).', '', '**'+conclusion+'**', '',
             '| Plat | Référence kcal | IA kcal | Écart kcal | Erreur relative | Énergie dans le seuil |', '| --- | ---: | ---: | ---: | ---: | --- |']
    cards = []
    for result in run['results']:
        case = cases[result['caseId']]; ref = case['reference']; title = case['title']
        photo = os.path.relpath(ROOT/case['image'], out).replace(os.sep, '/')
        esc = html.escape
        if 'evaluation' in result:
            evaluation = result['evaluation']; calories = evaluation['metrics']['caloriesKcal']; status = 'DANS LES SEUILS' if evaluation['nutritionWithinTolerance'] else 'ÉCART HORS SEUIL'
            lines.append(f'| {title} | {number(ref["caloriesKcal"])} | {number(calories["prediction"])} | {number(calories["signedError"])} | {number(calories["relativeErrorPercent"])} % | {"Oui" if calories["withinTolerance"] else "Non"} |')
            rows = ''.join(f'<tr><th>{METRICS[k][0]} ({METRICS[k][1]})</th><td>{number(v["reference"])}</td><td>{number(v["prediction"])}</td><td>{number(v["signedError"])}</td><td>± {number(v["tolerance"])}</td><td class="{"ok" if v["withinTolerance"] else "bad"}">{"Dans le seuil" if v["withinTolerance"] else "Hors seuil"}</td></tr>' for k,v in evaluation['metrics'].items())
            missing = [' / '.join(c['alternatives']) for c in evaluation['recognitionKeywordChecks'] if not c['found']]
            recognition = 'Indices attendus retrouvés (à confirmer à la lecture).' if not missing else 'À examiner : indices absents pour ' + '; '.join(missing) + '.'
            details = f'<p><b>Nom prédit :</b> {esc(evaluation["predictedDishName"])} · {number(result["seconds"])} s</p><p>{esc(recognition)}</p><p class="muted">Confiance déclarée par le modèle : {number(evaluation["confidencePercent"])} %. Ce chiffre ne mesure pas sa précision réelle.</p><div class="scroll"><table><thead><tr><th>Mesure</th><th>Référence</th><th>IA</th><th>IA − référence</th><th>Tolérance</th><th>Résultat</th></tr></thead><tbody>{rows}</tbody></table></div><p class="muted">Énergie de référence recalculée par 4P + 4G + 9L : {number(ref["caloriesFromMacrosKcal"])} kcal. La colonne principale conserve l’énergie publiée.</p><details><summary>Ingrédients et explication proposés par le modèle</summary><ul>'+''.join(f'<li>{esc(i["name"])} : {number(i["estimatedGrams"])} g</li>' for i in evaluation['predictedIngredients'])+f'</ul><p>{esc(evaluation["explanation"])}</p></details>'
        else:
            status='ERREUR TECHNIQUE'; details=f'<p class="bad">{esc(result["error"])}</p>'
            lines.append(f'| {title} | {number(ref["caloriesKcal"])} | — | — | — | Erreur technique |')
        ingredients=''.join(f'<li>{esc(i["name"])} : {number(i["massGrams"])} g</li>' for i in case['ingredients'])
        cards.append(f'<article><div class="case-top"><div><small>CAS {esc(case["id"])} · {esc(case["sourceDishId"])}</small><h2>{esc(title)}</h2></div><span class="tag {"ok" if status=="DANS LES SEUILS" else "bad"}">{status}</span></div><div class="case-body"><figure><img src="{esc(photo)}" alt="{esc(title)}"><figcaption>Photo originale Nutrition5k · {number(ref["massGrams"])} g pesés</figcaption><a href="{esc(case["imageUrl"])}">Photo source</a> · <a href="{esc(case["metadataUrl"])}">Annotations source</a></figure><div>{details}<details><summary>Tous les ingrédients et masses de référence</summary><ul>{ingredients}</ul></details><p class="muted">{esc(case["notes"])}</p></div></div></article>')
    lines += ['', '## Seuils et portée', '',
              'Énergie : ± max(50 kcal, 25 % de la référence). Chaque macro : ± max(5 g, 30 %). Masse : ± max(30 g, 30 %), affichée séparément. Seuils de projet fixés avant la première inférence, sans statut de norme scientifique.', '',
              'Les calories Nutrition5k proviennent de compositions de référence associées aux ingrédients pesés ; elles ne sont pas une mesure calorimétrique directe. Les différences avec 4P+4G+9L sont conservées et visibles.', '',
              'Le nom du plat est un contrôle par mots-clés dans le titre et les ingrédients. Il peut manquer un synonyme ou ne pas détecter une erreur : la lecture qualitative reste nécessaire. La masse de l’IA est la somme de ses ingrédients estimés.', '',
              'Cinq cas ne suffisent pas à établir une fiabilité générale. Une seule inférence par photo ne caractérise pas non plus la variabilité. Les photos de cafétéria sont différentes des photos prises au téléphone.', '',
              '## Sources et reproductibilité', '',
              '[Nutrition5k — source et licence](https://github.com/google-research-datasets/Nutrition5k). Données CC BY 4.0, Thames et al., CVPR 2021.', '',
              'Les URL individuelles et références complètes sont dans `../../references.json`. `resultats.json` contient la configuration, les empreintes des fichiers, les réponses et les erreurs. Les réponses API originales sont dans `raw/`. Aucune image n’a été ajoutée au journal personnel : base H2 éphémère séparée.', '']
    (out/'rapport.md').write_text('\n'.join(lines))
    css='''*{box-sizing:border-box}body{margin:0;background:#f6f5f0;color:#25382e;font:15px/1.65 system-ui,-apple-system,sans-serif}main{max-width:1220px;margin:auto;padding:45px 28px}h1,h2{font-family:Georgia,serif;font-weight:400;line-height:1.2}h1{font-size:44px;margin:12px 0 20px}h2{font-size:27px;margin:8px 0}a{color:#8e4935}small,.muted,figcaption{color:#677569;font-size:12px}.summary{display:grid;grid-template-columns:repeat(3,1fr);gap:16px;margin:30px 0}.summary>div,article,.method{background:#fffefa;border:1px solid #dfe3d8;border-radius:16px;padding:24px}.summary strong{font-size:32px;display:block;font-weight:500}.conclusion{padding:18px 22px;background:#f6e5dc;border-radius:10px}.method{margin:24px 0}article{margin:25px 0}.case-top{display:flex;justify-content:space-between;align-items:start;gap:15px;border-bottom:1px solid #e4e6dc;padding-bottom:18px;margin-bottom:20px}.tag{border-radius:6px;padding:6px 10px;font-size:10px;font-weight:700;white-space:nowrap}.ok{color:#346340}.bad{color:#a24530}.tag.ok{background:#e6efdf}.tag.bad{background:#f8e6db}.case-body{display:grid;grid-template-columns:310px 1fr;gap:25px}figure{margin:0}figure img{width:100%;border-radius:10px}figure a{font-size:11px}figcaption{margin:6px 0}.scroll{overflow:auto}table{border-collapse:collapse;min-width:530px;width:100%;font-size:12px}th,td{text-align:right;border-bottom:1px solid #e2e5dc;padding:10px 7px}th:first-child{text-align:left}details{margin:14px 0;padding:12px;border:1px solid #e4e6dc;border-radius:8px;font-size:12px}summary{cursor:pointer;font-weight:600}li{margin:4px 0}.method li{font-size:13px}footer{margin-top:30px;color:#677569;font-size:12px}@media(max-width:850px){.case-body{grid-template-columns:1fr}figure{max-width:480px}.summary{grid-template-columns:1fr}.case-top{flex-direction:column}main{padding:25px 16px}article{padding:17px}h1{font-size:34px}}'''
    document=f'''<!doctype html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Itadaki · Test Nutrition5k</title><style>{css}</style><main><small>ITADAKI · ÉVALUATION RÉELLE · {html.escape(run['createdAt'])}</small><h1>Cinq assiettes, des références vérifiables.</h1><p>Modèle : <b>{html.escape(run['configuration']['model'])}</b>. Les photos ont été envoyées seules, sans nom de plat ni réponse attendue. Aucune correction ni ajustement aux résultats après coup.</p><div class="summary"><div><strong>{energy['withinTolerance']} / {summary['total']}</strong>Énergie dans le seuil</div><div><strong>{summary['nutritionWithinTolerance']} / {summary['total']}</strong>Énergie + trois macros dans les seuils</div><div><strong>{summary['technicalErrors']}</strong>Erreur technique</div></div><p class="conclusion">{html.escape(conclusion)}</p><section class="method"><b>Comment lire ce test</b><ul><li>Énergie : ± max(50 kcal, 25 %) ; macros : ± max(5 g, 30 %) ; masse : ± max(30 g, 30 %), évaluée séparément. Ce sont des seuils de projet, fixés avant les tests.</li><li>Références : ingrédients pesés de Nutrition5k et compositions nutritionnelles associées. Ce ne sont pas des mesures calorimétriques directes.</li><li>Le contrôle de reconnaissance par mots-clés est une aide à la lecture, pas une preuve d'identification exacte.</li><li>Les cinq cas viennent du split officiel de test et n'ont pas été choisis selon les réponses du modèle. Cinq images et un passage ne démontrent pas une fiabilité générale.</li><li>Les tests passent par une instance Spring Boot et une base H2 éphémère distinctes de votre journal.</li></ul></section>{''.join(cards)}<footer>Source : <a href="https://github.com/google-research-datasets/Nutrition5k">Nutrition5k</a>, Thames et al., CVPR 2021 · <a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a>. Photos originales non modifiées. Titres français et évaluation : Itadaki.<br>MAE énergie : {number(energy['mae'])} kcal ; WAPE énergie : {number(energy['wapePercent'])} %. Fichiers détaillés : <a href="resultats.json">JSON</a> · <a href="comparaison.csv">CSV</a>.</footer></main></html>'''
    (out/'rapport.html').write_text(document)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validate-only',action='store_true',help='Vérifier les photos et annotations sans utiliser l’IA.')
    parser.add_argument('--output',type=Path,help='Répertoire de résultats, neuf ou vide.')
    parser.add_argument('--repeats',type=int,default=1,choices=range(1,6),help='Nombre d’inférences indépendantes par image (1 à 5).')
    args=parser.parse_args()
    manifest=json.loads((ROOT/'references.json').read_text())
    validate_dataset(manifest)
    print(f'Références validées : {len(manifest["cases"])} photos originales et annotations cohérentes.',flush=True)
    if args.validate_only:return 0
    project=ROOT.parent/'itadaki'; jar=project/'target/itadaki-1.0.0-SNAPSHOT.jar'
    if not jar.is_file():raise RuntimeError('JAR absent. Exécuter ./mvnw package dans le dossier itadaki.')
    model=os.environ.get('OLLAMA_MODEL','gemma3:4b'); ollama=os.environ.get('OLLAMA_BASE_URL','http://localhost:11434')
    tags=http_json(ollama,'/api/tags',timeout=5)
    model_info=next((m for m in tags.get('models',[]) if m.get('name')==model or m.get('model')==model),None)
    if not model_info:raise RuntimeError(f'Modèle {model} absent. Démarrez LANCER.command pour le rendre disponible.')
    now=datetime.now(ZoneInfo('Europe/Paris')); stamp=now.strftime('%Y-%m-%d_%H%M%S')
    out=(args.output or ROOT/'resultats'/(stamp+'_'+re.sub(r'[^a-zA-Z0-9_-]','_',model))).resolve()
    if out.exists() and any(out.iterdir()):raise RuntimeError('Le dossier de résultats doit être neuf ou vide pour préserver les résultats antérieurs.')
    (out/'raw').mkdir(parents=True,exist_ok=True)
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
    base=f'http://127.0.0.1:{port}'
    command=['java','-jar',str(jar),'--server.address=127.0.0.1',f'--server.port={port}',
             '--spring.datasource.url=jdbc:h2:mem:itadaki_benchmark;DB_CLOSE_DELAY=-1',
             '--spring.jpa.hibernate.ddl-auto=create-drop','--spring.profiles.active=benchmark',
             '--itadaki.ai.mode=ollama','--spring.ai.model.chat=ollama',f'--spring.ai.ollama.chat.options.model={model}',
             f'--spring.ai.ollama.base-url={ollama}']
    log=(out/'application.log').open('w')
    process=subprocess.Popen(command,cwd=project,stdout=log,stderr=subprocess.STDOUT)
    run={'createdAt':now.isoformat(),'manifestSha256':sha256(ROOT/'references.json'),'jarSha256':sha256(jar),
         'ollamaModel':model_info,'configuration':{},'method':'image-only / fresh meal / no reference in prompt / ephemeral H2',
         'repeats':args.repeats,'thresholds':manifest['thresholds'],'results':[]}
    try:
        deadline=time.monotonic()+45
        while time.monotonic()<deadline:
            if process.poll() is not None:raise RuntimeError('L’application isolée n’a pas démarré ; voir application.log.')
            try:
                config=http_json(base,'/api/config',timeout=2)
                if config.get('mode')!='ollama':raise RuntimeError('Mode démo détecté : test refusé.')
                if config.get('nutritionBasis')=='PER_100G':raise RuntimeError('Cette version utilise des références pour 100 g : lancez benchmark_per100g.py. Le protocole V1 ne peut pas évaluer ces résultats.')
                run['configuration']=config;break
            except (urllib.error.URLError,TimeoutError):time.sleep(.4)
        else:raise RuntimeError('L’application isolée ne répond pas après 45 secondes.')
        for repeat in range(1,args.repeats+1):
            for case in manifest['cases']:
                print(f'[{repeat}/{args.repeats}] Photo {case["id"]} : inférence aveugle…',flush=True)
                started=time.monotonic();result={'caseId':case['id'],'repeat':repeat}
                try:
                    response=infer_photo(base,case)
                    (out/'raw'/f'{case["id"]}_{repeat}.json').write_text(json.dumps(response,ensure_ascii=False,indent=2)+'\n')
                    result['evaluation']=evaluate(case,response,manifest['thresholds'])
                    e=result['evaluation'];c=e['metrics']['caloriesKcal']
                    print(f'  {e["predictedDishName"]} : {c["prediction"]:.1f} kcal / référence {c["reference"]:.1f} ; écart {c["signedError"]:+.1f} ; énergie {"dans le seuil" if c["withinTolerance"] else "HORS SEUIL"}.',flush=True)
                except Exception as error:
                    result['error']=str(error);print('  ERREUR : '+str(error),flush=True)
                result['seconds']=round(time.monotonic()-started,3);run['results'].append(result)
                # Sauvegarde progressive : un échec ultérieur ne perd pas les observations précédentes.
                run['summary']=aggregate(run['results']);make_reports(out,manifest,run)
    finally:
        process.terminate()
        try:process.wait(timeout=15)
        except subprocess.TimeoutExpired:process.kill();process.wait(timeout=5)
        log.close()
    run['summary']=aggregate(run['results']);make_reports(out,manifest,run)
    summary=run['summary']
    print(f'\nRAPPORT : {out / "rapport.html"}',flush=True)
    print(f'Énergie dans le seuil : {summary["metrics"]["caloriesKcal"]["withinTolerance"]}/{summary["total"]}. Énergie + macros : {summary["nutritionWithinTolerance"]}/{summary["total"]}. Erreurs techniques : {summary["technicalErrors"]}.',flush=True)
    return 0 if summary['nutritionWithinTolerance']==summary['total'] else 1

if __name__=='__main__':
    try:sys.exit(main())
    except (Exception,KeyboardInterrupt) as error:
        print(f'Impossible de terminer le test : {error}',file=sys.stderr);sys.exit(2)
