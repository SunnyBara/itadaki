'use strict';
const $ = selector => document.querySelector(selector);
const h = value => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const icon = name => `<svg aria-hidden="true"><use href="#i-${name}"/></svg>`;
const number = value => value == null ? '—' : new Intl.NumberFormat('fr-FR', {maximumFractionDigits:1}).format(value);
const state = {config:null, page:0, days:7, statisticsMode:'average', statistics:null, meal:null, preview:null, pending:false, refresh:0};
let toastTimer;
state.editorDraft = null;
state.saveRevision = null;
const safeHref = value => { try { const u = new URL(value,location.origin); return ['http:','https:'].includes(u.protocol) ? u.href : '#'; } catch { return '#'; } };
const provenance = value => value?.publisher || 'Recette personnelle';

async function api(path, options = {}) {
  const response = await fetch('/api' + path, options);
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new Error(problem?.detail || `La requête a échoué (${response.status}).`);
  }
  return response.status === 204 ? null : response.json();
}
function jsonRequest(method, body) {
  return {method, headers:{'Content-Type':'application/json'}, body:JSON.stringify(body)};
}
function toast(message, error = false) {
  const element = $('#toast');
  element.textContent = message;
  element.classList.toggle('error', error);
  element.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => {element.hidden = true;}, error ? 8000 : 4500);
}
function dateTime(value) {
  return new Intl.DateTimeFormat('fr-FR', {day:'numeric', month:'short', hour:'2-digit', minute:'2-digit', timeZone:state.config?.timeZone || 'Europe/Paris'}).format(new Date(value));
}
function localDate(date = new Date()) {
  const parts = new Intl.DateTimeFormat('en-CA', {year:'numeric', month:'2-digit', day:'2-digit', timeZone:state.config?.timeZone || 'Europe/Paris'}).formatToParts(date);
  const get = type => parts.find(part => part.type === type).value;
  return `${get('year')}-${get('month')}-${get('day')}`;
}
function shiftDay(day, amount) {
  const date = new Date(day + 'T12:00:00Z');
  date.setUTCDate(date.getUTCDate() + amount);
  return date.toISOString().slice(0,10);
}
function sourceLabel(source) {
  return ({DEMO:'IDENTIFICATION SIMULÉE', OLLAMA:'IDENTIFICATION IA', REFERENCE:'RÉFÉRENCE CHOISIE', RECIPE:'VOTRE RECETTE', PORTION:'PORTION DÉCLARÉE', MANUAL:'ANCIENNE CORRECTION', RECIPE_SAVE:'RECETTE VALIDÉE', RECIPE_SOURCE:'RECETTE CONSULTÉE'})[source] || source;
}
function openDialog(id) {
  const dialog = $('#' + id);
  if (!dialog.open) dialog.showModal();
  document.body.classList.add('busy-dialog');
}
function closeDialog(id) {
  if (state.pending) return;
  $('#' + id).close();
}
for (const dialog of document.querySelectorAll('dialog')) {
  dialog.addEventListener('cancel', event => {if (state.pending) event.preventDefault();});
  dialog.addEventListener('close', () => {
    if (!document.querySelector('dialog[open]')) document.body.classList.remove('busy-dialog');
  });
}
function newMeal() {
  if (state.pending) return;
  $('#upload-form').reset();
  $('#upload-error').textContent = '';
  $('#photo-preview').hidden = true;
  $('#drop-copy').hidden = false;
  $('#file-name').textContent = 'Votre photo reste dans ce journal local.';
  if (state.preview) {URL.revokeObjectURL(state.preview); state.preview = null;}
  const date = new Date();
  date.setMinutes(date.getMinutes() - date.getTimezoneOffset());
  $('#eaten-at').value = date.toISOString().slice(0,16);
  $('#eaten-at').max = date.toISOString().slice(0,16);
  openDialog('upload-dialog');
}
function previewPhoto() {
  const file = $('#photo-input').files[0];
  $('#upload-error').textContent = '';
  if (!file) return;
  if (!['image/jpeg','image/png'].includes(file.type) || file.size > 8 * 1024 * 1024) {
    $('#upload-error').textContent = 'Choisissez une image JPEG ou PNG de 8 Mo maximum.';
    $('#photo-input').value = '';
    $('#photo-preview').hidden = true;
    $('#drop-copy').hidden = false;
    return;
  }
  if (state.preview) URL.revokeObjectURL(state.preview);
  state.preview = URL.createObjectURL(file);
  $('#photo-preview').src = state.preview;
  $('#photo-preview').hidden = false;
  $('#drop-copy').hidden = true;
  $('#file-name').textContent = `${file.name} · ${number(file.size / 1024 / 1024)} Mo · Cliquez pour changer`;
}
$('#photo-input').addEventListener('change', previewPhoto);
const drop = $('#drop-zone');
for (const type of ['dragenter','dragover']) drop.addEventListener(type, event => {event.preventDefault(); drop.classList.add('dragging');});
for (const type of ['dragleave','drop']) drop.addEventListener(type, event => {event.preventDefault(); drop.classList.remove('dragging');});
drop.addEventListener('drop', event => {
  if (state.pending || !event.dataTransfer.files.length) return;
  const transfer = new DataTransfer(); transfer.items.add(event.dataTransfer.files[0]);
  $('#photo-input').files = transfer.files; previewPhoto();
});
$('#upload-form').addEventListener('submit', async event => {
  event.preventDefault();
  if (state.pending) return;
  const date = new Date($('#eaten-at').value);
  if (Number.isNaN(date.getTime())) {$('#upload-error').textContent = 'Choisissez une date valide.'; return;}
  const body = new FormData();
  body.append('photo', $('#photo-input').files[0]); body.append('eatenAt', date.toISOString());
  const button = $('#upload-submit');
  const original = button.innerHTML;
  setBusy(true, button, state.config?.mode === 'demo' ? 'Création de la démonstration…' : 'Analyse en cours…');
  $('#upload-error').textContent = '';
  try {
    const meal = await api('/meals', {method:'POST', body});
    setBusy(false, button, original);
    closeDialog('upload-dialog');
    state.page = 0;
    await refresh();
    state.editorDraft = null; state.meal = meal; renderDetail(); openDialog('detail-dialog');
    toast('Repas ajouté à votre journal.');
  } catch (error) {$('#upload-error').textContent = error.message;}
  finally {setBusy(false, button, original);}
});
function setBusy(busy, button, label) {
  state.pending = busy;
  const dialog = button.closest('dialog');
  if (dialog) for (const element of dialog.querySelectorAll('button,input,textarea')) element.disabled = busy;
  button.innerHTML = busy ? `<span class="spinner" aria-hidden="true"></span>${h(label)}` : label;
  button.setAttribute('aria-busy', String(busy));
}
async function refresh() {
  await Promise.all([loadMeals(), loadStatistics()]);
}
async function loadMeals() {
  const requestedPage = state.page;
  try {
    const data = await api(`/meals?page=${requestedPage}&size=12`);
    if (requestedPage !== state.page) return;
    if (!data.content.length && state.page > 0) {state.page--; return loadMeals();}
    $('#meals').innerHTML = data.content.length ? data.content.map(mealCard).join('') : `<div class="empty-state">${icon('camera')}<strong>Votre journal commence ici.</strong><span>Ajoutez votre première assiette pour garder le fil de vos repas.</span><button class="button secondary" data-action="new">${icon('plus')}Mon premier repas</button></div>`;
    $('#pagination').innerHTML = data.totalPages > 1 ? `<button class="button secondary" data-page="${data.page - 1}" ${data.page === 0 ? 'disabled' : ''}>Précédent</button><span>Page ${data.page + 1} sur ${data.totalPages}</span><button class="button secondary" data-page="${data.page + 1}" ${data.page + 1 >= data.totalPages ? 'disabled' : ''}>Suivant</button>` : '';
  } catch (error) {
    $('#meals').innerHTML = `<div class="empty-state error-state">${h(error.message)}<button class="button secondary" data-action="retry">Réessayer</button></div>`;
  }
}
function mealCard(meal) {
  const a = meal.latestAnalysis, e = a.estimate, current = e.basis === 'PER_100G';
  const label = current ? (e.reference ? 'RÉFÉRENCE' : 'À PRÉCISER') : 'ANCIENNE ANALYSE';
  const energy = current && e.reference ? `${number(a.calories)} <small>kcal / 100 g</small>` : '<small>Référence à préciser</small>';
  return `<button class="meal-card" data-meal="${meal.id}" aria-label="Consulter ${h(e.dishName)}"><img class="meal-photo" src="${h(meal.photoUrl)}" alt="${h(e.dishName)}" loading="lazy"><div class="meal-info"><div class="meal-time"><span>${h(dateTime(meal.eatenAt))}</span><span>${label}</span></div><h3>${h(e.dishName)}</h3><div class="meal-energy"><strong>${energy}</strong>${icon('arrow')}</div><div class="meal-macros">${current && e.reference ? `<span>P ${number(e.proteinGrams)} g</span><span>G ${number(e.carbohydrateGrams)} g</span><span>L ${number(e.fatGrams)} g</span>` : '<span>Choisir une référence ou une recette</span>'}</div>${e.portionGrams != null && a.portionCalories != null ? `<p class="portion-card-note">${number(e.portionGrams)} g déclarés · ${number(a.portionCalories)} kcal</p>` : ''}</div></button>`;
}
function statisticsSummary(data,mode) {
  const reportingDays=data.days.filter(day => day.countedMeals>0).length, average=mode==='average';
  const totals=[['Énergie',data.calories,'kcal'],['Protéines',data.proteinGrams,'g'],['Glucides',data.carbohydrateGrams,'g'],['Lipides',data.fatGrams,'g']];
  return {reportingDays,average,values:totals.map(([label,value,unit]) => [label,average ? (reportingDays ? value/reportingDays : null) : value,average ? unit+' / jour' : unit])};
}
function renderStatisticsCards(data) {
  const summary=statisticsSummary(data,state.statisticsMode);
  $('#statistics-label').textContent=summary.average ? 'Moyenne par jour renseigné' : 'Total sur la période';
  $('#statistics-context').textContent=summary.average ? (summary.reportingDays ? `${summary.reportingDays} jour(s) avec portions déclarées sur ${data.days.length}. Moyenne des apports renseignés uniquement ; les journées peuvent être incomplètes.` : 'Aucune portion déclarée : la moyenne ne peut pas être calculée.') : `Somme des ${data.countedMeals} portion(s) déclarée(s) sur la période sélectionnée.`;
  $('#stats').innerHTML=summary.values.map(([label,value,unit]) => `<div class="stat"><div class="stat-label">${label}</div><div class="stat-value">${number(value)}<small>${unit}</small></div></div>`).join('');
}
async function loadStatistics() {
  const request = ++state.refresh;
  const to = localDate(), from = shiftDay(to, -(state.days - 1));
  try {
    const data = await api(`/statistics?from=${from}&to=${to}`);
    if (request !== state.refresh) return;
    const formatDay = day => new Intl.DateTimeFormat('fr-FR',{day:'numeric', month:'long', timeZone:'UTC'}).format(new Date(day+'T12:00:00Z'));
    $('#period-label').textContent = `${formatDay(from)} — ${formatDay(to)} · ${data.countedMeals} repas avec portion déclarée · ${data.unquantifiedMeals} à quantifier`;
    $('#meal-count').textContent = `${data.countedMeals} / ${data.mealCount} repas quantifiés`;
    state.statistics=data;renderStatisticsCards(data);
    const maximum = Math.max(100, ...data.days.map(day => day.calories));
    const chart = $('#chart');
    chart.classList.toggle('month', state.days > 7);
    chart.setAttribute('aria-label', data.days.map(day => day.countedMeals>0 ? `${day.date} : ${day.calories} kilocalories déclarées` : `${day.date} : aucune portion renseignée`).join('; '));
    chart.innerHTML = data.days.map((day,index) => {
      const label = state.days === 7 ? new Intl.DateTimeFormat('fr-FR',{weekday:'short',timeZone:'UTC'}).format(new Date(day.date+'T12:00:00Z')) : (index % 5 === 0 || index === data.days.length-1 ? day.date.slice(8) : '');
      return `<div class="bar-col" title="${h(formatDay(day.date))} : ${day.countedMeals>0 ? number(day.calories)+' kcal déclarées' : 'aucune portion renseignée'}"><span class="bar-value">${day.countedMeals>0 ? number(day.calories) : ''}</span><div class="bar ${day.countedMeals === 0 ? 'zero' : ''} ${day.date === to ? 'today' : ''}" style="height:${Math.max(2, day.calories / maximum * 100)}px"></div><span class="bar-date">${h(label)}</span></div>`;
    }).join('');
  } catch (error) {
    if (request !== state.refresh) return;
    $('#period-label').textContent = error.message;
    state.statistics=null;$('#statistics-context').textContent='';$('#stats').innerHTML = ''; $('#chart').innerHTML = '';
  }
}
async function showMeal(id) {
  if (state.pending) return;
  try {state.editorDraft = null; state.meal = await api('/meals/' + id); renderDetail(); openDialog('detail-dialog');}
  catch (error) {toast(error.message,true);}
}
const recipePreviews = new Map();
function activeRecipeDraft(analysis) {return analysis.source === 'REFERENCE' ? null : analysis.estimate.recipeDraft;}
function recipePreviewKey(meal) {return `${meal.id}:${meal.analyses.at(-1).revision}:${meal.analyses.at(-1).estimate.reference?.id || "none"}`;}
function sourceIngredientLabel(name) {
  return ({'bacon':'Bacon / lardons','egg yolks':'Jaunes d’œufs','salt':'Sel','black pepper':'Poivre noir','creme fraiche':'Crème fraîche'})[name.toLowerCase()] || name;
}
function sourceIngredientQuantity(i) {
  if(i.proposedGrams != null)return number(i.proposedGrams)+' g';
  const text=(i.quantityText || '').trim();
  if(/^[0-9]+(?:[.,][0-9]+)?$/.test(text) && i.referenceCount != null)return number(i.observedCount ?? i.referenceCount)+' unité(s) · poids à confirmer';
  if(text.toLowerCase()==='as required')return 'Selon le goût · poids non renseigné';
  return text || 'Quantité à confirmer';
}
function usedRecipeCard(analysis, interactive) {
  const e=analysis.estimate, ref=e.reference;
  if(ref?.components?.length) return `<section class="reference-box used-recipe"><p class="small-heading">Recette utilisée</p><strong>${h(ref.label)}</strong><ul class="used-recipe-ingredients">${ref.components.map(i => `<li><span>${h(i.foodName)}</span><b>${number(i.grams)} g</b></li>`).join('')}</ul><p class="form-note">Quantités de la recette complète · poids après préparation : ${number(ref.preparedWeightGrams)} g.</p></section>`;
  const preview=interactive && state.meal ? recipePreviews.get(recipePreviewKey(state.meal)) : null;
  const draft=activeRecipeDraft(analysis) || preview?.recipe;
  if(draft) return `<section class="reference-box used-recipe"><p class="small-heading">Recette utilisée comme référence</p><strong>${h(draft.name)}</strong><p>${h(provenance(draft.provenance))}</p><ul class="used-recipe-ingredients">${draft.ingredients.filter(i => i.retained).map(i => `<li><span>${h(sourceIngredientLabel(i.name))}</span><b>${h(sourceIngredientQuantity(i))}</b></li>`).join('')}</ul><p class="form-note">Quantités de la recette de travail${draft.sourceServings ? ', ramenées à une portion de référence' : ' complète ; nombre de portions non renseigné'}. Les unités repérées peuvent adapter ces quantités ; ce ne sont pas des poids mesurés sur la photo.</p><p class="form-note">Les kcal ci-dessus restent une moyenne Ciqual tant que cette recette et son poids final ne sont pas confirmés.</p>${draft.provenance?.sourceUrl ? `<a href="${h(safeHref(draft.provenance.sourceUrl))}" target="_blank" rel="noopener">Voir la recette source ↗</a>` : ''}${interactive ? '<button class="button secondary" data-action="edit-source-preview">Affiner cette recette</button>' : ''}</section>`;
  return `<section class="reference-box used-recipe"><p class="small-heading">Recette utilisée</p><p>${preview?.loading ? 'Recherche de la recette et de ses quantités dans l’API TheMealDB…' : 'Aucune recette détaillée disponible pour le moment.'}</p>${preview?.error ? `<p class="form-note">${h(preview.error)}</p>` : ''}<p class="form-note">Une fiche Ciqual fournit une moyenne nutritionnelle, sans liste d’ingrédients ni grammages.</p></section>`;
}
async function loadMealRecipeSource() {
  const meal=state.meal, a=meal.analyses.at(-1), e=a.estimate, key=recipePreviewKey(meal);
  if(!e.reference || activeRecipeDraft(a) || e.reference.components?.length || !e.observations?.length || recipePreviews.has(key)) return;
  if(recipePreviews.size>=50)recipePreviews.delete(recipePreviews.keys().next().value);
  recipePreviews.set(key,{loading:true});
  try {
    const result=await api('/recipes/suggest',jsonRequest('POST',{dishName:e.reference.label,referenceId:e.reference.id,observations:e.observations}));
    recipePreviews.set(key,{recipe:result.recipe,loading:false});
  } catch(error) {recipePreviews.set(key,{loading:false,error:error.message});}
  if(state.meal && recipePreviewKey(state.meal)===key)renderDetail($('#detail-dialog .detail-tab.active')?.dataset.tab || 'recipe');
}
function nutrition(analysis, interactive = false) {
  const e = analysis.estimate, ref = e.reference, current = e.basis === 'PER_100G';
  if (!current) return `<span class="source-tag">ANCIENNE ESTIMATION D’ASSIETTE</span><p class="form-note">Cette analyse utilisait des poids et nutriments estimés par le modèle. Elle est conservée dans l’historique et exclue du suivi actuel. Choisissez une référence pour 100 g ou relancez l’identification.</p>`;
  let content = `<span class="source-tag">${h(sourceLabel(analysis.source))} · V${analysis.revision}</span>`;
  if (!ref) content += `<div class="energy-focus energy-unavailable"><p class="small-heading">Énergie de référence</p><p class="nutrition-total">— <small>kcal / 100 g</small></p><p class="form-note">À calculer après confirmation d’une référence compatible.</p></div><div class="reference-missing"><h3>Référence à préciser</h3><p>L’identification ou la composition reste à confirmer. Précisez les aliments dans « Préciser le plat », ou renseignez votre recette avec ses quantités. Aucune valeur nutritionnelle n’est attribuée sans référence compatible.</p></div>`;
  else content += `<div class="energy-focus"><p class="small-heading">Énergie de référence</p><p class="nutrition-total">${number(analysis.calories)} <small>kcal / 100 g</small></p><div class="macro-row"><span><strong>${number(e.proteinGrams)} g</strong>Protéines / 100 g</span><span><strong>${number(e.carbohydrateGrams)} g</strong>Glucides / 100 g</span><span><strong>${number(e.fatGrams)} g</strong>Lipides / 100 g</span></div></div><details class="nutrition-source"><summary>Source des kcal / 100 g</summary><div class="reference-box"><span class="small-heading">Base nutritionnelle du calcul</span><strong>${h(ref.label)}</strong><p>${h(ref.sourceName)} · ${h(ref.sourceVersion)}${ref.type === 'USER_RECIPE' ? ' · enregistrée' : ref.type === 'RECIPE_DRAFT' ? ' · non enregistrée' : ''}</p>${ref.sourceUrl ? `<a href="${h(safeHref(ref.sourceUrl))}" target="_blank" rel="noopener">Consulter la source ↗</a>` : '<span>Recette fournie par vous</span>'}${ref.type === 'CIQUAL_FOOD' ? ` · <a href="/api/catalog/foods/${encodeURIComponent(ref.id)}" target="_blank" rel="noopener">Fiche consultée ↗</a>` : ''}<p class="form-note">${h(ref.notes || 'Référence moyenne pour 100 g.')}</p>${ref.type === 'CIQUAL_FOOD' ? '<p class="form-note">Cette fiche donne une composition moyenne, sans recette détaillée associée. Vous pouvez renseigner la vôtre dans « Ma recette ».</p>' : ''}</div></details>`;
  content += usedRecipeCard(analysis,interactive);
  if (!interactive && ref?.components?.length) content += `<details class="recipe-used"><summary>Voir la recette utilisée</summary><div class="recipe-table-scroll"><table class="recipe-table"><thead><tr><th>Ingrédient de référence</th><th>Quantité</th><th>kcal</th><th>P</th><th>G</th><th>L</th></tr></thead><tbody>${ref.components.map(c => `<tr><th><a href="/api/catalog/foods/${encodeURIComponent(c.foodId)}" target="_blank" rel="noopener">${h(c.foodName)}</a>${c.notes ? `<small>${h(c.notes)}</small>` : ''}</th><td>${number(c.grams)} g</td><td>${number(c.per100g.energyKcal*c.grams/100)}</td><td>${number(c.per100g.proteinGrams*c.grams/100)} g</td><td>${number(c.per100g.carbohydrateGrams*c.grams/100)} g</td><td>${number(c.per100g.fatGrams*c.grams/100)} g</td></tr>`).join('')}</tbody></table></div><p class="form-note">Quantités pour la recette complète. Poids final après préparation : ${number(ref.preparedWeightGrams)} g. Nutriments = somme des ingrédients × 100 / poids final.</p></details>`;
  if (e.ingredients?.length) content += `<p class="small-heading">Aliments repérés ou précisés</p><p class="observed-foods">${e.observations?.length ? e.observations.map(o => `<span>${h(o.name)}${o.count != null ? ' × '+o.count : ''}</span>`).join('') : e.ingredients.map(i => `<span>${h(i.name)}</span>`).join('')}</p>`;
  if (interactive && ref?.components?.length) content += ref.type === 'USER_RECIPE' ? '<p class="saved-recipe-label">Cette recette est enregistrée avec sa provenance. Modifiez-la dans « Ma recette » pour créer une variante.</p>' : '<button type="button" class="button secondary" data-action="open-save-recipe">Enregistrer comme recette personnelle</button>';
  if (e.uncertainties?.length) content += `<details class="uncertainties"><summary>Hypothèses et points à préciser</summary><ul>${e.uncertainties.map(t => `<li>${h(t)}</li>`).join('')}</ul></details>`;
  if (interactive && ref) content += `<form id="portion-form" class="portion-form"><label class="field">Votre quantité consommée (facultatif, en g)<input type="number" name="grams" min="0.1" max="10000" step="0.1" value="${e.portionGrams ?? ''}" placeholder="Poids mesuré ou quantité connue"></label><p class="form-note">Aucun poids n’est déduit de la photo. Cette quantité permet le calcul du repas et son ajout au suivi.</p>${analysis.portionCalories != null ? `<p class="portion-result"><strong>${number(analysis.portionCalories)} kcal</strong> pour vos ${number(e.portionGrams)} g déclarés</p>` : ''}<p id="portion-error" class="form-error" role="alert"></p><button class="button secondary" type="submit">${e.portionGrams == null ? 'Calculer ma portion' : 'Mettre à jour ma portion'}</button>${e.portionGrams != null ? '<button class="button quiet" type="button" data-action="clear-portion">Retirer la portion</button>' : ''}</form>`;
  return content;
}
function renderDetail(tab) {
  const meal = state.meal, current = meal.analyses.at(-1), e = current.estimate;
  tab ??= !e.reference && state.config?.mode !== 'demo' ? 'feedback' : 'recipe';
  loadMealRecipeSource();
  const tabs = [['recipe','Ma recette'],['reference','Autres références'],['feedback','Préciser le plat'],['history',`Historique (${meal.analyses.length})`]];
  $('#detail-content').innerHTML = `<div class="detail-top"><div><h2 id="detail-title">${h(e.dishName)}</h2><p class="muted">${h(dateTime(meal.eatenAt))} · ${meal.analyses.length} version${meal.analyses.length > 1 ? 's' : ''}</p></div><button class="icon-button" data-close="detail-dialog" aria-label="Fermer">${icon('close')}</button></div><div class="detail-layout"><div><img class="detail-image" src="${h(meal.photoUrl)}" alt="Photo de ${h(e.dishName)}"><p class="form-note">La photo sert à identifier le plat. Les valeurs de référence sont données pour 100 g ; elles ne décrivent pas une portion pesée sur l’image.</p></div><div>${nutrition(current,true)}</div></div><div class="detail-tabs" role="tablist" aria-label="Affiner le repas">${tabs.map(([key,label]) => `<button class="detail-tab ${tab === key ? 'active' : ''}" role="tab" id="tab-${key}" aria-selected="${tab === key}" aria-controls="detail-panel" data-tab="${key}">${label}</button>`).join('')}</div><div id="detail-panel" role="tabpanel" aria-labelledby="tab-${tab}">${detailPanel(tab)}</div><div class="detail-actions"><span class="muted">Sources et versions conservées avec votre photo.</span><button class="button quiet" data-action="delete">Supprimer ce repas</button></div>`;
  $('#feedback-form')?.addEventListener('submit',submitFeedback);
  $('#recipe-form')?.addEventListener('submit',submitRecipe);
  $('#portion-form')?.addEventListener('submit',submitPortion);
  $('#reference-search-form')?.addEventListener('submit',event => {event.preventDefault();searchReferences();});
  if (tab === 'reference') searchReferences();
}
function detailPanel(tab) {
  const meal = state.meal, e = meal.analyses.at(-1).estimate;
  if (tab === 'history') return [...meal.analyses].reverse().map(a => `<details class="version"><summary>Version ${a.revision} · ${h(sourceLabel(a.source))} · ${a.estimate.basis === 'PER_100G' ? (a.calories == null ? 'Référence à préciser' : number(a.calories)+' kcal / 100 g') : 'Ancienne estimation'}</summary><p class="muted">${h(dateTime(a.createdAt))}</p>${a.feedback ? `<p class="explanation"><strong>Précision :</strong> ${h(a.feedback)}</p>` : ''}${nutrition(a)}</details>`).join('');
  if (tab === 'recipe') return `${activeRecipeDraft(meal.analyses.at(-1)) && !state.editorDraft ? `<details class="draft-preview"><summary>Examiner le brouillon de recette proposé par l’IA</summary><p class="form-note">Ce brouillon reste à confirmer ; les calories affichées utilisent uniquement la référence nutritionnelle indiquée au-dessus.</p>${recipeDraftSummary(activeRecipeDraft(meal.analyses.at(-1)),e)}</details>` : ''}${recipeEditor(e)}`;
  if (tab === 'feedback') {
    if (state.config.mode === 'demo') return '<p class="form-note">L’identification IA est indisponible en démo. Vous pouvez choisir une référence ou renseigner une recette sans modèle.</p>';
    return `<form id="feedback-form"><label class="field">Précisez le plat ou les aliments visibles<textarea name="message" required maxlength="2000" placeholder="Ex. : c’est du tofu fumé, pas du poulet. Les pâtes sont à la sauce tomate."></textarea></label><p class="form-note">La photo sera réexaminée et le catalogue consulté à nouveau. Pour un calcul avec votre recette et vos quantités, utilisez « Ma recette ».</p><p id="detail-error" class="form-error" role="alert"></p><button class="button primary" type="submit">Réexaminer le plat</button></form>`;
  }
  return `<form id="reference-search-form"><label class="field">Chercher un plat, un aliment ou une recette enregistrée<input id="reference-query" minlength="2" maxlength="120" required value="${h(e.dishName.slice(0,120))}" placeholder="Ex. : hamburger, œuf brouillé, pâtes bolognaise…"></label><button class="button secondary" type="submit">Rechercher dans le catalogue</button></form><p class="form-note">Seules les références compatibles avec le plat identifié sont proposées. Pour corriger le plat, utilisez « Préciser le plat ». Une référence moyenne reste approximative.</p><p id="detail-error" class="form-error" role="alert"></p><div id="reference-results" class="food-results" aria-live="polite"></div>`;
}
function recipeDraftSummary(draft,e) {
  return `<section class="recipe-draft-summary"><p class="eyebrow">RECETTE DE RÉFÉRENCE CONSULTÉE</p><h3>${h(draft.name)}</h3><p>${h(provenance(draft.provenance))} ${draft.provenance?.sourceUrl ? `· <a href="${h(safeHref(draft.provenance.sourceUrl))}" target="_blank" rel="noopener">Ouvrir la recette source ↗</a>` : ''}</p><ul>${draft.adaptations.map(t => `<li>${h(t)}</li>`).join('')}</ul><details><summary>Ingrédients retenus et adaptations proposées</summary><ul class="draft-ingredients">${draft.ingredients.map(i => `<li><strong>${h(i.name)}</strong><span>Source : ${h(i.quantityText || 'quantité non précisée')}</span>${i.observedCount != null ? `<b>${i.observedCount} unité(s) repérée(s)${i.referenceCount != null ? ' · référence : '+number(i.referenceCount) : ''}</b>` : ''}<span>${i.proposedGrams != null ? 'Quantité de recette proposée : '+number(i.proposedGrams)+' g' : 'Poids de cet ingrédient à confirmer'}</span><small>${h(i.adaptation)}</small></li>`).join('')}</ul></details>${e.reference?.type === 'CIQUAL_FOOD' ? '<p class="form-note">Le chiffre pour 100 g ci-dessus est une moyenne Ciqual provisoire. Il ne prétend pas intégrer cette adaptation tant que les quantités de recette ne sont pas complétées.</p>' : ''}<button class="button secondary" type="button" data-action="edit-draft">Affiner avec ces ingrédients</button></section>`;
}
function recipeEditor(e) {
  const draft = state.editorDraft;
  const components = e.reference?.components || [];
  const rows = draft ? draft.ingredients.filter(i => i.retained).map(i => recipeRow({foodId:i.foodId,foodName:i.foodName,grams:i.proposedGrams,unitCount:i.observedCount ?? i.referenceCount,name:i.name,adaptation:i.adaptation})).join('') : components.length ? components.map(c => recipeRow({...c,name:c.foodName})).join('') : recipeRow();
  const origin = draft?.provenance || (components.length ? e.reference?.provenance : null);
  const name = draft?.name || (components.length ? e.reference.label : e.dishName);
  const weight = draft ? draft.proposedPreparedWeightGrams : e.reference?.preparedWeightGrams;
  const servings = draft ? 1 : (e.reference?.servings ?? 1);
  return `<form id="recipe-form"><p class="form-note">Les détails visibles sont conservés. Les poids proposés viennent de la recette source et de ses adaptations ; ils ne sont pas mesurés sur la photo. Complétez les quantités manquantes et vérifiez la cuisson des fiches alimentaires.</p><label class="field">Nom de la recette de travail<input name="name" required maxlength="160" value="${h(name)}"></label><div class="provenance-box"><label class="field">Provenance<input name="publisher" required maxlength="120" value="${h(provenance(origin))}" ${origin?.type === 'PUBLISHED' ? 'readonly' : ''}></label>${origin?.sourceUrl ? `<a href="${h(safeHref(origin.sourceUrl))}" target="_blank" rel="noopener">${h(origin.publisher)} · voir l’original ↗</a>` : '<p class="form-note">Recette personnelle : les aliments seront référencés dans Ciqual.</p>'}</div><div id="recipe-rows">${rows}</div><button class="button quiet" type="button" data-action="add-recipe-row">${icon('plus')}Ajouter un ingrédient</button><div class="recipe-yield-grid"><label class="field">Poids final de toute la recette, après préparation (g)<input name="preparedWeightGrams" type="number" min="1" max="100000" step="0.1" required value="${weight ?? ''}" placeholder="À confirmer après cuisson"></label><label class="field">Nombre de portions dans cette recette de référence<input name="servings" type="number" min="0.1" max="1000" step="0.1" required value="${servings}"></label></div><label class="field">Recette, cuisson et précisions<textarea name="notes" maxlength="2000" placeholder="Précisez la cuisson, les ingrédients modifiés et vos mesures.">${h(draft ? draft.adaptations.join('\n') : e.reference?.notes || '')}</textarea></label><p id="detail-error" class="form-error" role="alert"></p><button class="button primary" type="submit">Calculer pour 100 g sans sauvegarder</button></form>`;
}
function recipeSearchForm(scope,mode) {
  const dish=mode==='DISH';
  const input=dish ? '<input name="prompt" required maxlength="160" placeholder="Ex. : pizza Margherita, pâtes carbonara, poutine…">' : '<textarea name="prompt" required maxlength="1000" placeholder="Ex. : J’ai des petits pois, des carottes, des pâtes et du jambon. Que puis-je préparer ?"></textarea>';
  return `<form class="recipe-discovery-form" data-scope="${scope}" data-mode="${mode}"><label class="field">${dish ? 'Nom du plat recherché' : 'Les ingrédients que vous avez'}${input}</label><div class="recipe-search-options"><label class="field">Provenance<select name="publisher"><option value="ANY">Recettes personnelles + API TheMealDB</option><option value="PERSONAL">Recettes personnelles</option><option value="TheMealDB">API TheMealDB</option></select></label><label class="check-field"><input name="publicApi" type="checkbox" checked> Consulter aussi l’API TheMealDB</label></div><p class="form-note">${dish ? 'Trouvez une recette du plat demandé, avec ses ingrédients et quantités.' : 'L’IA cherche des recettes adaptées à vos ingrédients et indique les ajouts ou adaptations possibles. Aucun ingrédient de placard n’est présumé disponible.'}</p><button class="button secondary" type="submit">${dish ? 'Trouver une recette de ce plat' : 'Trouver des recettes avec mes ingrédients'}</button><p class="recipe-discovery-error form-error" role="alert"></p></form><div class="recipe-discovery-results" data-results="${scope}" aria-live="polite"></div>`;
}
function initRecipeSearchViews() {
  const root=$('#recipe-discovery'), modes=[['DISH','Avec le nom du plat'],['INGREDIENTS','À partir de mes ingrédients']];
  root.innerHTML=`<div class="detail-tabs recipe-mode-tabs" role="tablist" aria-label="Comment chercher une recette">${modes.map(([mode,label],i) => `<button type="button" class="detail-tab ${i===0 ? 'active' : ''}" role="tab" id="recipe-mode-${mode}" aria-controls="recipe-panel-${mode}" aria-selected="${i===0}" tabindex="${i===0 ? 0 : -1}" data-recipe-search-mode="${mode}">${label}</button>`).join('')}</div>${modes.map(([mode],i) => `<div class="recipe-search-panel" id="recipe-panel-${mode}" role="tabpanel" aria-labelledby="recipe-mode-${mode}" ${i===0 ? '' : 'hidden'}>${recipeSearchForm('global-'+mode,mode)}</div>`).join('')}`;
  root.addEventListener('click',event => {
    const button=event.target.closest('[data-recipe-search-mode]');if(!button)return;
    for(const tab of root.querySelectorAll('[data-recipe-search-mode]')) {
      const active=tab===button;tab.classList.toggle('active',active);tab.setAttribute('aria-selected',String(active));tab.tabIndex=active ? 0 : -1;
      $('#recipe-panel-'+tab.dataset.recipeSearchMode).hidden=!active;
    }
  });
  root.addEventListener('keydown',event => {
    const tab=event.target.closest('[data-recipe-search-mode]');if(!tab || !['ArrowLeft','ArrowRight','Home','End'].includes(event.key))return;
    event.preventDefault();const mode=event.key==='Home' ? 'DISH' : event.key==='End' ? 'INGREDIENTS' : tab.dataset.recipeSearchMode==='DISH' ? 'INGREDIENTS' : 'DISH';
    const button=$('#recipe-mode-'+mode);button.click();button.focus();
  });
  for(const form of root.querySelectorAll('.recipe-discovery-form'))form.addEventListener('submit',discoverRecipes);
}
function humanRecipeText(text) {
  return String(text || '').replace(/\b(READY|ADAPT|LOW|MATCH)\b/g,code => ({READY:'réalisable',ADAPT:'à adapter',LOW:'peu pertinente',MATCH:'recette trouvée'})[code]);
}
async function discoverRecipes(event) {
  event.preventDefault();
  const form=event.currentTarget, values=new FormData(form), mode=form.dataset.mode, target=document.querySelector(`[data-results="${form.dataset.scope}"]`);
  const button=form.querySelector('[type=submit]');button.disabled=true;
  form.querySelector('.recipe-discovery-error').textContent='';target.textContent='L’IA consulte les outils de recettes…';
  try {
    const result=await api('/recipes/search',jsonRequest('POST',{prompt:values.get('prompt').trim(),availableIngredients:[],publisher:values.get('publisher'),searchPublicApi:values.has('publicApi'),mode}));
    if(!target.isConnected)return;
    const responseText=`${result.answer ? `<p class="recipe-answer">${h(humanRecipeText(result.answer))}</p>` : ''}${mode==='INGREDIENTS' && result.interpretedIngredients?.length ? `<p class="form-note"><strong>Ingrédients compris :</strong> ${h(result.interpretedIngredients.join(', '))}</p>` : ''}`;
    target.innerHTML=responseText+`${result.warnings.map(w => `<p class="form-note">${h(w)}</p>`).join('')}<p class="form-note">${h(result.cachePolicy)}</p>`+(result.suggestions.length ? result.suggestions.map(s => recipeSuggestion(s,mode)).join('') : '<p class="form-note">Aucune proposition retenue parmi les sources consultées.</p>');
  } catch(error) {target.textContent='';form.querySelector('.recipe-discovery-error').textContent=error.message;}
  finally {button.disabled=false;}
}
function recipeSuggestion(s,mode) {
  const recipe=s.recipe, assessment=s.assessment, dish=mode==='DISH';
  const labels={READY:'Réalisable avec vos ingrédients',ADAPT:'À compléter ou à adapter',LOW:'Peu pertinent avec vos ingrédients',MATCH:'Recette trouvée'};
  const evaluation=dish ? '<p class="coverage">Recette trouvée</p>' : assessment ? `<p class="coverage"><strong>${h(labels[assessment.relevance] || 'À vérifier')}</strong></p><p class="form-note">${h(humanRecipeText(assessment.explanation))}</p>` : '';
  const comparison=!dish && s.ingredientCoverage!=null ? `<p class="available-list">Présents : ${h(s.matchedIngredients.join(', ') || '—')}</p><p class="missing-list">À ajouter ou à adapter : <strong>${h(s.missingIngredients.join(', ') || 'aucun ingrédient manquant')}</strong></p>` : '';
  return `<article class="recipe-suggestion"><strong>${h(recipe.name)}</strong><span class="recipe-origin">${h(provenance(recipe.provenance))}${s.saved ? ' · enregistrée' : ' · consultée à la demande'}</span>${evaluation}${comparison}<details ${dish ? 'open' : ''}><summary>Ingrédients et quantités de la recette</summary><ul>${recipe.ingredients.map(i => `<li>${h(sourceIngredientLabel(i.name))} — ${h(i.quantityText || 'Quantité non renseignée')}</li>`).join('')}</ul></details>${recipe.provenance?.sourceUrl ? `<a href="${h(safeHref(recipe.provenance.sourceUrl))}" target="_blank" rel="noopener">Consulter la source ↗</a>` : ''}</article>`;
}
function openSaveRecipe() {
  const a = state.meal.analyses.at(-1), ref = a.estimate.reference;
  if (!ref?.components?.length) return;
  state.saveRevision = a.revision;
  $('#save-recipe-form').reset();$('#save-name').value = ref.label;
  $('#save-provenance').textContent = `Provenance conservée : ${ref.provenance?.publisher || ref.sourceName}. ${ref.sourceUrl || 'Recette personnelle sans source externe.'}`;
  $('#save-components').innerHTML = ref.components.map(c => `<li>${h(c.foodName)} — ${number(c.grams)} g${c.unitCount != null ? ' · '+c.unitCount+' unité(s)' : ''}</li>`).join('');
  $('#save-error').textContent = '';openDialog('save-recipe-dialog');
}
async function confirmSaveRecipe(event) {
  event.preventDefault();
  const form = event.currentTarget, values = new FormData(form), button = form.querySelector('[type=submit]'), original = button.innerHTML;
  setBusy(true,button,'Enregistrement confirmé…');
  try {
    state.meal = await api(`/meals/${state.meal.id}/recipe/save`,jsonRequest('POST',{name:values.get('name').trim(),confirmed:values.has('confirmed'),analysisRevision:state.saveRevision}));
    setBusy(false,button,original);closeDialog('save-recipe-dialog');renderDetail();await refresh();toast('Recette enregistrée avec sa provenance, disponible pour les prochains repas.');
  } catch (error) {$('#save-error').textContent = error.message;}
  finally {setBusy(false,button,original);}
}
async function searchReferences() {
  const input = $('#reference-query'), target = $('#reference-results');
  if (!input || input.value.trim().length < 2) return;
  const query = input.value.trim();
  target.textContent = 'Recherche des références…';
  try {
    const e=state.meal.analyses.at(-1).estimate;
    const params=new URLSearchParams({q:query,dish:e.dishName});
    for(const food of e.observations || [])params.append('observed',food.name);
    const matches = await api('/catalog/references?'+params);
    if ($('#reference-results') !== target) return;
    target.innerHTML = matches.length ? matches.map(f => `<div class="food-result"><div><strong>${h(f.label)}</strong><p>${number(f.per100g?.energyKcal)} kcal / 100 g · ${h(f.sourceName)}</p>${f.notes ? `<p class="muted">${h(f.notes)}</p>` : ''}</div><button class="button secondary" type="button" data-reference="${h(f.id)}">Utiliser</button></div>`).join('') : '<p class="form-note">Aucune référence complète trouvée. Essayez un nom plus simple ou renseignez votre recette.</p>';
  } catch (error) {target.textContent = error.message;}
}
function recipeRow(value = {}) {
  return `<div class="recipe-row"><div class="recipe-search"><input class="recipe-query" aria-label="Rechercher un ingrédient" minlength="2" maxlength="120" value="${h(value.name || '')}" placeholder="Aliment et cuisson"><button class="button secondary" type="button" data-action="search-recipe-food">Chercher</button></div><label class="field">Référence pour cet ingrédient<select class="recipe-food" required aria-label="Référence de l’ingrédient">${value.foodId ? `<option value="${h(value.foodId)}">${h(value.foodName || value.name)}</option>` : '<option value="">Recherchez puis sélectionnez un aliment</option>'}</select></label><div class="recipe-amounts"><label class="field">Quantité dans la recette (g)<input class="recipe-grams" type="number" min="0.1" max="100000" step="0.1" required value="${value.grams ?? ''}" placeholder="Poids de recette à confirmer"></label><label class="field">Nombre d’unités (si connu)<input class="recipe-count" type="number" min="1" max="1000" step="1" value="${Number.isInteger(value.unitCount) ? value.unitCount : ''}" placeholder="Ex. : 2 steaks"></label></div>${value.adaptation ? `<p class="form-note">${h(value.adaptation)}</p>` : ''}<button type="button" class="button quiet" data-action="remove-recipe-row">Retirer cet ingrédient</button><p class="recipe-search-error form-error" role="alert"></p></div>`;
}
async function searchRecipeFood(button) {
  const row = button.closest('.recipe-row'), query = row.querySelector('.recipe-query').value.trim(), select = row.querySelector('.recipe-food');
  if (query.length < 2) {row.querySelector('.recipe-search-error').textContent = 'Indiquez au moins deux caractères.';return;}
  button.disabled = true;
  try {
    const data = await api('/catalog/foods?q='+encodeURIComponent(query));
    select.innerHTML = '<option value="">Choisir la référence adaptée</option>'+data.map(f => `<option value="${h(f.id)}">${h(f.name)} — ${number(f.energyKcal)} kcal / 100 g</option>`).join('');
    row.querySelector('.recipe-search-error').textContent = data.length ? '' : 'Aucune référence complète. Essayez un autre nom.';
    select.focus();
  } catch (error) {row.querySelector('.recipe-search-error').textContent = error.message;}
  finally {button.disabled = false;}
}
async function submitFeedback(event) {
  event.preventDefault();
  const message = new FormData(event.currentTarget).get('message').trim();
  if (!message) return;
  await saveVersion(event.currentTarget.querySelector('[type=submit]'),`/meals/${state.meal.id}/analyses`,jsonRequest('POST',{message}));
}
async function submitRecipe(event) {
  event.preventDefault();
  const form = event.currentTarget, values = new FormData(form);
  const ingredients = [...form.querySelectorAll('.recipe-row')].map(row => ({foodId:row.querySelector('.recipe-food').value,grams:Number(row.querySelector('.recipe-grams').value),unitCount:row.querySelector('.recipe-count').value ? Number(row.querySelector('.recipe-count').value) : null}));
  if (!ingredients.length) {$('#detail-error').textContent = 'Ajoutez au moins un ingrédient de référence.';return;}
  const oldOrigin = state.editorDraft?.provenance || (state.meal.analyses.at(-1).estimate.reference?.components?.length ? state.meal.analyses.at(-1).estimate.reference.provenance : null);
  const origin = oldOrigin || {type:'PERSONAL',publisher:values.get('publisher').trim(),sourceUrl:null,originalUrl:null,sourceRecipeId:null,author:'',consultedAt:null};
  const body = {name:values.get('name').trim(),ingredients,preparedWeightGrams:Number(values.get('preparedWeightGrams')),notes:values.get('notes').trim(),servings:Number(values.get('servings')),provenance:{...origin,publisher:values.get('publisher').trim()}};
  await saveVersion(form.querySelector('[type=submit]'),`/meals/${state.meal.id}/recipe`,jsonRequest('POST',body));
}
async function submitPortion(event) {
  event.preventDefault();
  const raw = new FormData(event.currentTarget).get('grams');
  if (!raw) {$('#portion-error').textContent = 'Renseignez la quantité consommée ou retirez la portion déclarée.';return;}
  await saveVersion(event.currentTarget.querySelector('[type=submit]'),`/meals/${state.meal.id}/portion`,jsonRequest('PATCH',{grams:Number(raw)}),'portion-error');
}
async function saveVersion(button,path,options,errorId = 'detail-error') {
  if (state.pending) return;
  const original = button.innerHTML;
  if ($('#'+errorId)) $('#'+errorId).textContent = '';
  setBusy(true,button,'Consultation et calcul en cours…');
  try {
    state.meal = await api(path,options);
    if (path.endsWith('/recipe') || path.endsWith('/reference')) state.editorDraft = null;
    setBusy(false,button,original);renderDetail();await refresh();
    toast('Nouvelle version enregistrée. La bibliothèque de recettes reste inchangée tant que vous ne confirmez pas une sauvegarde.');
  } catch (error) {const target = $('#'+errorId);if (target) target.textContent = error.message;else toast(error.message,true);}
  finally {setBusy(false,button,original);}
}
async function deleteMeal(button) {
  if (state.pending) return;
  if (button.dataset.confirm !== 'yes') {
    button.dataset.confirm = 'yes'; button.textContent = 'Confirmer la suppression définitive'; button.classList.add('danger'); return;
  }
  const original = button.innerHTML;
  setBusy(true,button,'Suppression…');
  try {
    await api('/meals/' + state.meal.id,{method:'DELETE'});
    setBusy(false,button,original); closeDialog('detail-dialog');
    state.meal = null; await refresh(); toast('Le repas et sa photo ont été supprimés.');
  } catch (error) {toast(error.message,true);}
  finally {setBusy(false,button,original);}
}
document.addEventListener('click', event => {
  const button = event.target.closest('button');
  if (!button || button.disabled || state.pending) return;
  if (button.dataset.close) closeDialog(button.dataset.close);
  if (button.dataset.action === 'new') newMeal();
  if (button.dataset.action === 'retry') {if (state.config) refresh(); else init();}
  if (button.dataset.meal) showMeal(button.dataset.meal);
  if (button.dataset.page !== undefined) {state.page = Number(button.dataset.page); loadMeals();}
  if (button.dataset.days) {
    state.days = Number(button.dataset.days);
    for (const period of document.querySelectorAll('[data-days]')) {
      const active = period === button; period.classList.toggle('active',active); period.setAttribute('aria-pressed',String(active));
    }
    loadStatistics();
  }
  if(button.dataset.statisticsMode) {
    state.statisticsMode=button.dataset.statisticsMode;
    for(const control of document.querySelectorAll('[data-statistics-mode]')) {
      const active=control===button;control.classList.toggle('active',active);control.setAttribute('aria-pressed',String(active));
    }
    if(state.statistics)renderStatisticsCards(state.statistics);
  }
  if (button.dataset.tab) {renderDetail(button.dataset.tab); $('#tab-' + button.dataset.tab).focus();}
  if (button.dataset.reference) saveVersion(button,`/meals/${state.meal.id}/reference`,jsonRequest('PATCH',{referenceId:button.dataset.reference}));
  if (button.dataset.action === 'add-recipe-row' && document.querySelectorAll('.recipe-row').length < 40) $('#recipe-rows').insertAdjacentHTML('beforeend',recipeRow());
  if (button.dataset.action === 'remove-recipe-row') button.closest('.recipe-row').remove();
  if (button.dataset.action === 'search-recipe-food') searchRecipeFood(button);
  if (button.dataset.action === 'clear-portion') saveVersion(button,`/meals/${state.meal.id}/portion`,jsonRequest('PATCH',{grams:null}),'portion-error');
  if (button.dataset.action === 'edit-source-preview') {state.editorDraft = activeRecipeDraft(state.meal.analyses.at(-1)) || recipePreviews.get(recipePreviewKey(state.meal))?.recipe;renderDetail('recipe');}
  if (button.dataset.action === 'edit-draft') {state.editorDraft = state.meal.analyses.at(-1).estimate.recipeDraft;renderDetail('recipe');}
  if (button.dataset.action === 'open-save-recipe') openSaveRecipe();
  if (button.dataset.action === 'delete') deleteMeal(button);
});
document.addEventListener('keydown', event => {
  if (!event.target.matches('.detail-tab[data-tab]') || state.pending) return;
  if (!['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) return;
  event.preventDefault();
  const tabs = ['recipe','reference','feedback','history'];
  const current = tabs.indexOf(event.target.dataset.tab);
  const index = event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length-1 : (current + (event.key === 'ArrowRight' ? 1 : tabs.length-1)) % tabs.length;
  renderDetail(tabs[index]); $('#tab-' + tabs[index]).focus();
});
$('#save-recipe-form').addEventListener('submit',confirmSaveRecipe);
initRecipeSearchViews();
async function init() {
  try {
    state.config = await api('/config');
    const demo = state.config.mode === 'demo';
    $('#mode-badge').textContent = demo ? 'Mode démo' : 'IA locale · Ciqual';
    $('#mode-badge').classList.toggle('demo',demo); $('#demo-banner').hidden = !demo;
    if (demo) {
      $('#analysis-note').textContent = 'Mode démo : l’identification est simulée. La composition pour 100 g sera réellement consultée dans Ciqual.';
      $('#upload-submit').innerHTML = `${icon('camera')}Créer un exemple de démonstration`;
    }
    await refresh();
  } catch (error) {
    $('#mode-badge').textContent = 'Hors connexion';
    $('#meals').innerHTML = `<div class="empty-state error-state">${h(error.message)}<button class="button secondary" data-action="retry">Réessayer</button></div>`;
    toast('Impossible de joindre le serveur. Vérifiez que l’application est lancée.',true);
  }
}
init();
