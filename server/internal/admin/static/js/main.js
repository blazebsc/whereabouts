import"./main-Ci-lluHu.js";import{$ as n,a as d,f,b as x,e as o}from"./admin-BD4wnv9x.js";const g=[["users","Accounts","ri-user-line"],["groups","Groups","ri-team-line"],["sessions","Sessions","ri-smartphone-line"],["timed_shares","Timed shares","ri-share-forward-line"],["push_notifications","Push queue","ri-notification-3-line"]];function b(t,e,r){return`
        <div class="bg-card border border-border rounded-xl p-5">
            <div class="flex items-center justify-between mb-2">
                <p class="text-sm text-muted-foreground">${t}</p>
                <i class="${e} text-muted-foreground"></i>
            </div>
            <span class="text-3xl font-bold text-foreground">${r}</span>
        </div>`}const l=t=>t.replace(/has([A-Z])/g,"Has $1").replace(/([a-z])([A-Z])/g,"$1 $2").replace(/([A-Z])([A-Z][a-z])/g,"$1 $2").replace(/^./,e=>e.toUpperCase());function h(t){n("#cfg-badges").innerHTML=["emailEnabled","registrationOpen","maintenanceMode"].map(e=>`<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-medium border ${t[e]?"bg-success/10 border-success/30 text-success":"bg-muted/40 border-border text-muted-foreground"}">${l(e)}: ${t[e]?"on":"off"}</span>`).join(""),n("#cfg-values").innerHTML=[["sessionTTLDays",e=>e+" days"],["maxShareHours",e=>e+" h"],["historyUploadJitter",e=>e+" %"],["photonURL",o],["mapTilerToken",e=>e?o(e):'<span class="text-muted-foreground">not set</span>']].map(([e,r])=>`
            <div class="flex items-center justify-between gap-4">
                <span class="text-muted-foreground">${l(e)}</span>
                <span class="font-medium text-right break-all normal-case font-mono text-xs">${r(t[e])}</span>
            </div>`).join(""),n("#cfg-plans").innerHTML=(t.plans||[]).map(e=>{const r=Object.entries(e).filter(([s])=>s.endsWith("Limit")),i=Object.entries(e).filter(([s])=>s.startsWith("has"));return`
            <div class="bg-card border border-border rounded-xl p-5">
                <div class="flex items-center justify-between mb-3">
                    <span class="font-semibold text-foreground">${o(e.planType||"plan")}</span>
                    <span class="text-xs px-2 py-0.5 rounded-full bg-primary/10 text-primary font-medium">plan</span>
                </div>
                <div class="grid grid-cols-2 sm:grid-cols-3 gap-x-4 gap-y-1.5 text-sm mb-3">
                    ${r.map(([s,a])=>`
                    <div class="flex items-center justify-between gap-2">
                        <span class="text-muted-foreground">${l(s)}</span>
                        <span class="font-medium">${o(a)}</span>
                    </div>`).join("")}
                </div>
                <div class="flex flex-wrap gap-2">
                    ${i.map(([s,a])=>`
                    <span class="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-xs font-medium ${a?"bg-success/10 text-success":"bg-muted/40 text-muted-foreground line-through"}">${o(l(s).replace(/^Has /,""))}</span>`).join("")}
                </div>
            </div>`}).join("")||'<div class="bg-card border border-border rounded-xl p-5 text-sm text-muted-foreground">No plans configured.</div>'}let p="";async function c(){if(!document.hidden)try{const[t,e,r,i]=await Promise.all([d("/stats"),d("/health"),d("/config"),d("/log")]),s=JSON.stringify([t,e,r,i]);if(s===p)return;p=s,n("#cards").innerHTML=g.map(([a,u,m])=>b(u,m,t[a]??0)).join(""),n("#h-version").textContent=e.version||"—",n("#h-uptime").textContent=e.uptime||"—",n("#h-db").textContent=f(e.dbBytes??0),n("#h-now").textContent=x(e.now),h(r),n("#log").innerHTML=(i||[]).map(a=>`
                <tr class="hover:bg-muted/30">
                    <td class="px-4 py-1.5 text-muted-foreground whitespace-nowrap align-top">${o(a.time)}</td>
                    <td class="px-4 py-1.5 break-all">${o(a.text)}</td>
                </tr>`).join("")||'<tr><td class="px-4 py-3 text-muted-foreground">No requests yet.</td></tr>'}catch(t){console.error(t)}}n("#refresh").addEventListener("click",c);c();setInterval(c,5e3);
