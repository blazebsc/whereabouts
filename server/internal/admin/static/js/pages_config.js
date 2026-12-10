import"./main-Ci-lluHu.js";import{$ as a,a as u,e as c}from"./admin-BD4wnv9x.js";const b=["emailEnabled","registrationOpen","maintenanceMode"],y=["sessionTTLDays","maxShareHours","historyUploadJitter"],g=["photonURL","mapTilerToken"],x=t=>t.replace(/has([A-Z])/g,"Has $1").replace(/([a-z])([A-Z])/g,"$1 $2").replace(/([A-Z])([A-Z][a-z])/g,"$1 $2").replace(/^./,e=>e.toUpperCase());let i=[],d=[];const l={planType:"free",groupsLimit:0,membersLimit:0,devicesLimit:0,placesLimit:0,privacyZonesLimit:0,personalPlacesLimit:0,historyDaysLimit:0,personalHistoryDaysLimit:0,paralinoIdsLimit:0,personalDevicesLimit:0,hasLocationRequests:!1,hasOngoingRealtime:!1,hasBestLocationPerformance:!1,hasSharingAlerts:!1,hasLowBatteryAlerts:!1,hasPersonalSpace:!1};function m(t,e,s){const r="w-full px-3 py-2 bg-muted/50 border border-border rounded-lg text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-primary/20 focus:border-primary";return typeof s=="boolean"?`<label class="flex items-center gap-2 text-sm cursor-pointer">
                <input type="checkbox" data-idx="${t}" data-key="${e}" ${s?"checked":""}
                    class="w-4 h-4 rounded border-border text-primary focus:ring-primary">
                <span class="${s?"text-success":"text-muted-foreground"}">${c(x(e).replace(/^Has /,""))}</span>
            </label>`:`<input type="${typeof s=="number"?"number":"text"}" data-idx="${t}" data-key="${e}" value="${c(s)}"
            class="${r}">`}function p(){a("#plans").innerHTML=i.map((t,e)=>`
        <div class="border border-border rounded-xl p-4">
            <div class="flex items-center justify-between mb-3">
                <span class="text-sm font-semibold text-foreground">${c(t.planType||"plan "+(e+1))}</span>
                <button type="button" class="rm-plan px-2 py-1 text-xs font-medium rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 transition-colors" data-idx="${e}">
                    <i class="ri-delete-bin-line mr-1"></i>Remove
                </button>
            </div>
            <div class="grid grid-cols-1 sm:grid-cols-3 gap-3 mb-3">
                ${d.filter(s=>typeof t[s]!="boolean").map(s=>`
                <div>
                    <label class="block text-xs font-medium text-muted-foreground mb-1">${c(x(s))}</label>
                    ${m(e,s,t[s])}
                </div>`).join("")}
            </div>
            <div class="flex flex-wrap gap-x-5 gap-y-2">
                ${d.filter(s=>typeof t[s]=="boolean").map(s=>m(e,s,t[s])).join("")}
            </div>
        </div>`).join("")||'<p class="text-sm text-muted-foreground">No plans. Click "Add plan" to create one.</p>'}a("#plans").addEventListener("input",t=>{const e=t.target;if(!e.dataset.key)return;const s=i[+e.dataset.idx];if(s&&(s[e.dataset.key]=e.type==="checkbox"?e.checked:e.type==="number"?parseInt(e.value,10)||0:e.value,e.dataset.key==="planType")){const r=e.closest(".border"),n=r&&r.querySelector(".font-semibold");n&&(n.textContent=s.planType||"plan")}});a("#plans").addEventListener("click",t=>{const e=t.target.closest(".rm-plan");e&&(i.splice(+e.dataset.idx,1),p())});a("#add-plan").addEventListener("click",()=>{const t={};for(const e of d)t[e]=typeof l[e]=="boolean"?!1:typeof l[e]=="number"?0:"";i.push(Object.keys(t).length?t:{...l}),p()});async function v(){const t=await u("/config");for(const e of b)a("#"+e).checked=!!t[e];for(const e of y)a("#"+e).value=t[e]??0;for(const e of g)a("#"+e).value=t[e]??"";i=t.plans&&t.plans.length?t.plans:[{...l}],d=Object.keys(i[0]),p()}a("#form").addEventListener("submit",async t=>{var s,r,n,f;t.preventDefault();const e={};for(const o of b)e[o]=a("#"+o).checked;for(const o of y)e[o]=parseInt(a("#"+o).value,10)||0;for(const o of g)e[o]=a("#"+o).value;e.plans=i;try{await u("/config",{body:e}),a("#saved").textContent="Saved at "+new Date().toLocaleTimeString(),(r=(s=window.toast)==null?void 0:s.success)==null||r.call(s,"Config saved")}catch(o){(f=(n=window.toast)==null?void 0:n.error)==null||f.call(n,"Save failed: "+o.message)}});v();
