#!/usr/bin/env python3
"""Rapport lisible d'une comparaison locale Itadaki ; aucune inférence supplémentaire."""
import argparse,csv,html,json,statistics,os
from pathlib import Path
p=argparse.ArgumentParser(description=__doc__);p.add_argument('run',type=Path);a=p.parse_args();out=a.run.resolve();x=json.load(open(out/'resultats.json'));root=out.parents[1]
def esc(v):return html.escape(str(v))
def pct(v):return '—' if v is None else f'{v*100:.1f}'.replace('.',',')+' %'
def sec(v):return '—' if v is None else f'{v:.1f}'.replace('.',',')+' s'
def fraction(v,n):return f'{v}/{n}'
def obs(e):return ', '.join(o['name']+(f' × {o["count"]}' if o.get('count') is not None else '') for o in e.get('observations',[]))
decision_path=out/'selection.json';decision=json.loads(decision_path.read_text()) if decision_path.exists() else {}
headers=['Modèle','Groupes principaux retrouvés','Tous les groupes par image','Photos nouvelles','Risques protéiques','Comptages conformes','Burger exact','Vision médiane','Erreurs techniques','Score projet']
rows=[];summary=[]
for s in x['summary']:
 row=[s['model'],fraction(s['coreHits'],s['coreTotal'])+' · '+pct(s['coreRecall']),fraction(s['allCoreImages'],s['nutritionCases']),pct(s['newCoreRecall']),fraction(s['unsupportedProteinCases'],s['nutritionCases']),fraction(s['countCorrect'],s['countTrials']),fraction(s['burgerCorrect'],x['repetitions']),sec(s['medianVisionSeconds']),fraction(s['errors'],s['total']),f'{s["selectionScore"]:.1f}/100']
 rows.append('| '+' | '.join(row)+' |');summary.append('<tr>'+''.join('<td>'+esc(v)+'</td>' for v in row)+'</tr>')
notes=[
 'Trois modèles locaux, onze photos distinctes, deux passages par photo. Cinq images déjà utilisées pendant le développement, cinq nouvelles images Nutrition5k et un burger privé de diagnostic.',
 'Toutes les inférences passent par le vrai endpoint Spring Boot avec Spring AI, Ollama, JPA et une base H2 en mémoire. Le journal personnel n’est pas modifié. Le script Python orchestre et observe les tests ; il ne remplace aucune couche de l’application.',
 'Même prompt et schéma, température 0, seed 42, contexte 8192, maximum 1800 tokens. Les photos partent sous un nom neutre ; ni ingrédients attendus, ni masses, ni nutriments de référence ne sont transmis au modèle.',
 'Les poids, versions et empreintes des modèles, le JAR, le manifeste et les réponses brutes sont conservés dans les JSON. Les images des requêtes sont remplacées dans les traces par leurs empreintes ; les photos privées ne sont pas incluses dans ce rapport.',
 'Le temps de vision est observé au passage Spring AI → Ollama. Le temps global inclut les recherches de recettes et leur cache, dépendants du réseau. Le chargement textuel initial est exclu ; le premier traitement d’image peut encore initialiser le projecteur.',
 'Les groupes attendus sont des familles d’ingrédients principaux à retrouver lexicalement, pas une mesure de précision complète. Le rappel ne vérifie pas à lui seul l’absence d’ajouts. Les risques protéiques indiquent des noms non étayés par les annotations et demandent une relecture.',
 'Les comptages portent sur les nombres impossibles à déduire d’aliments mélangés ou découpés et sur les deux steaks / un pain du burger. Ce burger était déjà connu et un exemple de deux steaks figure dans le prompt commun : ce contrôle est diagnostique, sans indépendance garantie.',
 'La règle de sélection, écrite avant les appels, pondère à 70 % le rappel des groupes principaux, 20 % les cas sans assertion protéique non étayée et 10 % les comptages conformes. Éligibilité : au moins 95 % de succès techniques, chiffres fidèles aux sources et aucune portion inventée. À score égal, la médiane de vision départage.',
 'Deux répétitions au même seed ne sont pas des observations indépendantes. Les cinq nouvelles photos deviennent un corpus de sélection dès cette comparaison. Ces résultats ne prouvent pas une fiabilité générale et ne constituent pas une validation médicale.',
 'Les essais préliminaires sont exclus du classement : le premier a révélé un défaut du proxy HTTP, puis la série v2 a révélé un contrat qui interdisait count=null et laissait les descriptions sans borne. Les trois modèles ont été relancés avec le même contrat corrigé et un prompt vérifié par empreinte. Les résultats anciens et nouveaux ne sont pas mélangés.'
]
md=['# Comparaison des modèles multimodaux — 8 décembre 2026','',*['- '+v for v in notes[:5]],'','| '+' | '.join(headers)+' |','|'+' --- |'*len(headers),*rows,'',f'Choix selon la règle automatique : **{x.get("provisionalWinner") or "aucun modèle éligible"}**. La décision et les limites sont détaillées dans `selection.json` après relecture.','', '## Méthode et limites','',*['- '+v for v in notes[5:]],'','## Détail par photo','']
cards=[]
for case in x['cases']:
 md.extend(['',f'### Photo {case["id"]} : {case["title"]} · cohorte {case["cohort"]}',''])
 detail=[]
 for model in x['models']:
  rr=[r for r in x['results'] if r['caseId']==case['id'] and r['model']==model]
  parts=[]
  for r in rr:
   e=r.get('evaluation',{});line=f'Passage {r["repetition"]} : '+(r.get('error') or e.get('dishName','—'))
   md.extend(['',f'**{model} · {line}**',obs(e)])
   if e:
    numbers=f'Groupes {e["coreHits"]}/{e["coreTotal"]} ; risques protéiques : {", ".join(e["unsupportedProteinConcepts"]) or "aucun repéré"} ; comptage conforme : {e["countCorrect"]} ; vision : {sec(e["visionSeconds"])}.'
    md.append(numbers)
    parts.append('<p><b>'+esc(line)+'</b></p><p>'+esc(obs(e))+'</p><p class="muted">'+esc(numbers)+'</p>')
   else:parts.append('<p class="bad">'+esc(line)+'</p>')
  detail.append('<section><h3>'+esc(model)+'</h3>'+''.join(parts)+'</section>')
 
 if case['cohort']=='diagnostic':photo='<div class="private">Photo personnelle conservée en local.<br>Deux steaks et un pain confirmés par l’utilisateur.</div>'
 else:
  rel=os.path.relpath(root/case['image'],out).replace(os.sep,'/');photo='<img src="'+esc(rel)+'" alt="'+esc(case['title'])+'">'
 cards.append('<article><h2>'+esc(case['id']+' · '+case['title'])+'</h2><p class="muted">'+esc(case['cohort'])+'</p><div class="case">'+photo+'<div class="models">'+''.join(detail)+'</div></div></article>')
if decision:
 md[2:2]=['**Modèle retenu : '+decision['selectedModel']+'**','',*decision.get('reasons',[]),'']
(out/'rapport.md').write_text('\n'.join(md)+'\n')
css='body{margin:0;background:#f6f5f0;color:#25382e;font:15px/1.6 system-ui,sans-serif}main{max-width:1400px;padding:35px 25px;margin:auto}h1,h2{font-family:Georgia,serif;font-weight:400}h1{font-size:38px}h2{font-size:28px}.summary,article,.method{background:#fffefa;border:1px solid #dfe3d8;border-radius:16px;padding:24px;margin:24px 0}.scroll{overflow:auto}table{border-collapse:collapse;min-width:1200px;width:100%;font-size:12px}th,td{text-align:left;border-bottom:1px solid #ddd;padding:12px}th{background:#ecf0e8}.case{display:grid;grid-template-columns:260px 1fr;gap:22px}.case img{width:100%;border-radius:10px;align-self:start}.models{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:18px}.models section{min-width:0}h3{font-size:15px}.muted{color:#66766d;font-size:12px}.private{border:1px dashed #aaa;border-radius:10px;padding:20px;align-self:start}.bad{color:#a24530}a{color:#7a573d}li{margin:10px 0}code{overflow-wrap:anywhere}@media(max-width:1000px){.case{grid-template-columns:1fr}.case img{max-width:350px}.models{grid-template-columns:1fr}main{padding:20px 14px}}'
doc='<!doctype html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Itadaki · Comparaison des modèles</title><style>'+css+'</style><main><p class="muted">ITADAKI · SPRING AI + OLLAMA · 8 DÉCEMBRE 2026</p><h1>Choisir le modèle sur des réponses observables.</h1><p>Onze photos, deux passages et trois modèles. Les temps de vision sont séparés des consultations de recettes.</p><div class="summary"><h2>Comparaison</h2><div class="scroll"><table><thead><tr>'+''.join('<th>'+esc(v)+'</th>' for v in headers)+'</tr></thead><tbody>'+''.join(summary)+'</tbody></table></div><p>Choix selon la règle automatique : <b>'+esc(x.get('provisionalWinner') or 'aucun modèle éligible')+'</b>. Voir <a href="selection.json">la décision après relecture</a>.</p><p>Le score projet compare des comportements précis sur ce corpus. Il ne représente pas un pourcentage de fiabilité générale.</p></div><details class="method"><summary>Méthode, critères et limites</summary><ul>'+''.join('<li>'+esc(v)+'</li>' for v in notes)+'</ul></details>'+''.join(cards)+'<p>Sources : <a href="https://github.com/google-research-datasets/Nutrition5k">Nutrition5k · CC BY 4.0</a>, <a href="https://ollama.com/library/qwen3-vl">Qwen3-VL</a>, <a href="https://ollama.com/library/gemma3">Gemma 3</a>. <a href="protocole.json">Protocole</a> · <a href="resultats.json">Résultats et traces</a> · <a href="comparaison.csv">CSV</a>.</p></main></html>'
if decision:
 verdict='<div class="summary"><h2>Modèle retenu : '+esc(decision['selectedModel'])+'</h2><ul>'+''.join('<li>'+esc(reason)+'</li>' for reason in decision.get('reasons',[]))+'</ul></div>'
 doc=doc.replace('<h1>Choisir le modèle sur des réponses observables.</h1>','<h1>Choisir le modèle sur des réponses observables.</h1>'+verdict)
(out/'rapport.html').write_text(doc)
print(out/'rapport.html')
