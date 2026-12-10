import"./main-CtRNi2XU.js";import{$ as r,a as i,f,b as x,e as o}from"./admin-BD4wnv9x.js";const g=[["users","Accounts","ri-user-line"],["groups","Groups","ri-team-line"],["sessions","Sessions","ri-smartphone-line"],["timed_shares","Timed shares","ri-share-forward-line"],["push_notifications","Push queue","ri-notification-3-line"]];function b(t,e,a){return`
        <div class="bg-card border border-border rounded-xl p-5">
            <div class="flex items-center justify-between mb-2">
                <p class="text-sm text-muted-foreground">${t}</p>
                <i class="${e} text-muted-foreground"></i>
            </div>
            <span class="text-3xl font-bold text-foreground">${a}</span>
        </div>`}const l=t=>t.replace(/has([A-Z])/g,"Has $1").replace(/([a-z])([A-Z])/g,"$1 $2").replace(/([A-Z])([A-Z][a-z])/g,"$1 $2").replace(/^./,e=>e.toUpperCase());function h(t){r("#cfg-badges").innerHTML=["emailEnabled","registrationOpen","maintenanceMode"].map(e=>`<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-medium border ${t[e]?"bg-emerald-100 dark:bg-emerald-900/30 border-emerald-200 dark:border-emerald-900 text-emerald-700 dark:text-emerald-300":"bg-muted/40 border-border text-muted-foreground"}">${l(e)}: ${t[e]?"on":"off"}</span>`).join(""),r("#cfg-values").innerHTML=[["sessionTTLDays",e=>e+" days"],["maxShareHours",e=>e+" h"],["historyUploadJitter",e=>e+" %"],["photonURL",o],["mapTilerToken",e=>e?o(e):'<span class="text-muted-foreground">not set</span>']].map(([e,a])=>`
            <div class="flex items-center justify-between gap-4">
                <span class="text-muted-foreground">${l(e)}</span>
                <span class="font-medium text-right break-all normal-case font-mono text-xs">${a(t[e])}</span>
            </div>`).join(""),r("#cfg-plans").innerHTML=(t.plans||[]).map(e=>{const a=Object.entries(e).filter(([s])=>s.endsWith("Limit")),d=Object.entries(e).filter(([s])=>s.startsWith("has"));return`
            <div class="bg-card border border-border rounded-xl p-5">
                <div class="flex items-center justify-between mb-3">
                    <span class="font-semibold text-foreground">${o(e.planType||"plan")}</span>
                    <span class="text-xs px-2 py-0.5 rounded-full bg-primary/10 text-primary font-medium">plan</span>
                </div>
                <div class="grid grid-cols-2 sm:grid-cols-3 gap-x-4 gap-y-1.5 text-sm mb-3">
                    ${a.map(([s,n])=>`
                    <div class="flex items-center justify-between gap-2">
                        <span class="text-muted-foreground">${l(s)}</span>
                        <span class="font-medium">${o(n)}</span>
                    </div>`).join("")}
                </div>
                <div class="flex flex-wrap gap-2">
                    ${d.map(([s,n])=>`
                    <span class="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-xs font-medium ${n?"bg-emerald-100 dark:bg-emerald-900/30 text-emerald-700 dark:text-emerald-300":"bg-muted/40 text-muted-foreground line-through"}">${o(l(s).replace(/^Has /,""))}</span>`).join("")}
                </div>
            </div>`}).join("")||'<div class="bg-card border border-border rounded-xl p-5 text-sm text-muted-foreground">No plans configured.</div>'}let m="";async function p(){if(!document.hidden)try{const[t,e,a,d]=await Promise.all([i("/stats"),i("/health"),i("/config"),i("/log")]),s=JSON.stringify([t,e,a,d]);if(s===m)return;m=s,r("#cards").innerHTML=g.map(([n,c,u])=>b(c,u,t[n]??0)).join(""),r("#h-version").textContent=e.version||"—",r("#h-uptime").textContent=e.uptime||"—",r("#h-db").textContent=f(e.dbBytes??0),r("#h-now").textContent=x(e.now),h(a),r("#log").innerHTML=(d||[]).map(n=>`
                <tr class="hover:bg-muted/30">
                    <td class="px-4 py-1.5 text-muted-foreground whitespace-nowrap align-top">${o(n.time)}</td>
                    <td class="px-4 py-1.5 break-all">${o(n.text)}</td>
                </tr>`).join("")||'<tr><td class="px-4 py-3 text-muted-foreground">No requests yet.</td></tr>'}catch(t){console.error(t)}}r("#refresh").addEventListener("click",p);p();setInterval(p,5e3);
