import"./main-CPUQyglE.js";import{$ as s,a as u,e as c}from"./admin-BD4wnv9x.js";const b=["emailEnabled","registrationOpen","maintenanceMode"],y=["sessionTTLDays","maxShareHours","historyUploadJitter","bulkLocationApiThreshold","planGracePeriodFallbackSeconds","requestLogLines"],g=["photonURL","mapTilerToken","defaultPremiumPlan"],v=a=>a.replace(/has([A-Z])/g,"Has $1").replace(/([a-z])([A-Z])/g,"$1 $2").replace(/([A-Z])([A-Z][a-z])/g,"$1 $2").replace(/^./,t=>t.toUpperCase());let i=[],p=[];const d={planType:"free",groupsLimit:0,membersLimit:0,devicesLimit:0,placesLimit:0,privacyZonesLimit:0,personalPlacesLimit:0,historyDaysLimit:0,personalHistoryDaysLimit:0,paralinoIdsLimit:0,personalDevicesLimit:0,hasLocationRequests:!1,hasOngoingRealtime:!1,hasBestLocationPerformance:!1,hasSharingAlerts:!1,hasLowBatteryAlerts:!1,hasPersonalSpace:!1};function x(a,t,e){const o="w-full px-3 py-2 bg-muted/50 border border-border rounded-lg text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-primary/20 focus:border-primary";return typeof e=="boolean"?`<label class="flex items-center gap-2 text-sm cursor-pointer">
                <input type="checkbox" data-idx="${a}" data-key="${t}" ${e?"checked":""}
                    class="w-4 h-4 rounded border-border text-primary focus:ring-primary">
                <span class="${e?"text-success":"text-muted-foreground"}">${c(v(t).replace(/^Has /,""))}</span>
            </label>`:`<input type="${typeof e=="number"?"number":"text"}" data-idx="${a}" data-key="${t}" value="${c(e)}"
            class="${o}">`}function f(){s("#plans").innerHTML=i.map((a,t)=>`
        <div class="border border-border rounded-xl p-4">
            <div class="flex items-center justify-between mb-3">
                <span class="text-sm font-semibold text-foreground">${c(a.planType||"plan "+(t+1))}</span>
                <button type="button" class="rm-plan px-2 py-1 text-xs font-medium rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 transition-colors" data-idx="${t}">
                    <i class="ri-delete-bin-line mr-1"></i>Remove
                </button>
            </div>
            <div class="grid grid-cols-1 sm:grid-cols-3 gap-3 mb-3">
                ${p.filter(e=>typeof a[e]!="boolean").map(e=>`
                <div>
                    <label class="block text-xs font-medium text-muted-foreground mb-1">${c(v(e))}</label>
                    ${x(t,e,a[e])}
                </div>`).join("")}
            </div>
            <div class="flex flex-wrap gap-x-5 gap-y-2">
                ${p.filter(e=>typeof a[e]=="boolean").map(e=>x(t,e,a[e])).join("")}
            </div>
        </div>`).join("")||'<p class="text-sm text-muted-foreground">No plans. Click "Add plan" to create one.</p>'}function h(){s("#plans").addEventListener("input",t=>{const e=t.target;if(!e.dataset.key)return;const o=i[+e.dataset.idx];if(o&&(o[e.dataset.key]=e.type==="checkbox"?e.checked:e.type==="number"?parseInt(e.value,10)||0:e.value,e.dataset.key==="planType")){const l=e.closest(".border"),r=l&&l.querySelector(".font-semibold");r&&(r.textContent=o.planType||"plan")}}),s("#plans").addEventListener("click",t=>{const e=t.target.closest(".rm-plan");e&&(i.splice(+e.dataset.idx,1),f())}),s("#add-plan").addEventListener("click",()=>{const t={};for(const e of p)t[e]=typeof d[e]=="boolean"?!1:typeof d[e]=="number"?0:"";i.push(Object.keys(t).length?t:{...d}),f()});async function a(){const t=await u("/config");for(const e of b)s("#"+e).checked=!!t[e];for(const e of y)s("#"+e).value=t[e]??0;for(const e of g)s("#"+e).value=t[e]??"";i=t.plans&&t.plans.length?t.plans:[{...d}],p=Object.keys(i[0]),f()}s("#form").addEventListener("submit",async t=>{var o,l,r,m;t.preventDefault();const e={};for(const n of b)e[n]=s("#"+n).checked;for(const n of y)e[n]=parseInt(s("#"+n).value,10)||0;for(const n of g)e[n]=s("#"+n).value;e.plans=i;try{await u("/config",{body:e}),s("#saved").textContent="Saved at "+new Date().toLocaleTimeString(),(l=(o=window.toast)==null?void 0:o.success)==null||l.call(o,"Config saved")}catch(n){(m=(r=window.toast)==null?void 0:r.error)==null||m.call(r,"Save failed: "+n.message)}}),a()}document.addEventListener("page:show",a=>{a.detail&&a.detail.path==="/admin/pages/config.html"&&h()});h();
