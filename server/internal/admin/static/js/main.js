import"./main-CNTUPz0b.js";import{$ as r,a as d,f as c,b as u,e as n}from"./admin-BD4wnv9x.js";const f=[["users","Accounts","ri-user-line"],["groups","Groups","ri-team-line"],["sessions","Sessions","ri-smartphone-line"],["timed_shares","Timed shares","ri-share-forward-line"],["push_notifications","Push queue","ri-notification-3-line"]];function x(t,e,a){return`
        <div class="bg-card border border-border rounded-xl p-5">
            <div class="flex items-center justify-between mb-2">
                <p class="text-sm text-muted-foreground">${t}</p>
                <i class="${e} text-muted-foreground"></i>
            </div>
            <span class="text-3xl font-bold text-foreground">${a}</span>
        </div>`}const i=t=>t.replace(/has([A-Z])/g,"Has $1").replace(/([a-z])([A-Z])/g,"$1 $2").replace(/([A-Z])([A-Z][a-z])/g,"$1 $2").replace(/^./,e=>e.toUpperCase());function g(t){r("#cfg-badges").innerHTML=["emailEnabled","registrationOpen","maintenanceMode"].map(e=>`<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-medium border ${t[e]?"bg-emerald-100 dark:bg-emerald-900/30 border-emerald-200 dark:border-emerald-900 text-emerald-700 dark:text-emerald-300":"bg-muted/40 border-border text-muted-foreground"}">${i(e)}: ${t[e]?"on":"off"}</span>`).join(""),r("#cfg-values").innerHTML=[["sessionTTLDays",e=>e+" days"],["maxShareHours",e=>e+" h"],["historyUploadJitter",e=>e+" %"],["photonURL",n],["mapTilerToken",e=>e?n(e):'<span class="text-muted-foreground">not set</span>']].map(([e,a])=>`
            <div class="flex items-center justify-between gap-4">
                <span class="text-muted-foreground">${i(e)}</span>
                <span class="font-medium text-right break-all normal-case font-mono text-xs">${a(t[e])}</span>
            </div>`).join(""),r("#cfg-plans").innerHTML=(t.plans||[]).map(e=>{const a=Object.entries(e).filter(([s])=>s.endsWith("Limit")),l=Object.entries(e).filter(([s])=>s.startsWith("has"));return`
            <div class="bg-card border border-border rounded-xl p-5">
                <div class="flex items-center justify-between mb-3">
                    <span class="font-semibold text-foreground">${n(e.planType||"plan")}</span>
                    <span class="text-xs px-2 py-0.5 rounded-full bg-primary/10 text-primary font-medium">plan</span>
                </div>
                <div class="grid grid-cols-2 sm:grid-cols-3 gap-x-4 gap-y-1.5 text-sm mb-3">
                    ${a.map(([s,o])=>`
                    <div class="flex items-center justify-between gap-2">
                        <span class="text-muted-foreground">${i(s)}</span>
                        <span class="font-medium">${n(o)}</span>
                    </div>`).join("")}
                </div>
                <div class="flex flex-wrap gap-2">
                    ${l.map(([s,o])=>`
                    <span class="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-xs font-medium ${o?"bg-emerald-100 dark:bg-emerald-900/30 text-emerald-700 dark:text-emerald-300":"bg-muted/40 text-muted-foreground line-through"}">${n(i(s).replace(/^Has /,""))}</span>`).join("")}
                </div>
            </div>`}).join("")||'<div class="bg-card border border-border rounded-xl p-5 text-sm text-muted-foreground">No plans configured.</div>'}async function p(){if(!document.hidden)try{const[t,e,a,l]=await Promise.all([d("/stats"),d("/health"),d("/config"),d("/log")]);r("#cards").innerHTML=f.map(([s,o,m])=>x(o,m,t[s]??0)).join(""),r("#h-version").textContent=e.version||"—",r("#h-uptime").textContent=e.uptime||"—",r("#h-db").textContent=c(e.dbBytes??0),r("#h-now").textContent=u(e.now),g(a),r("#log").innerHTML=(l||[]).map(s=>`
                <tr class="hover:bg-muted/30">
                    <td class="px-4 py-1.5 text-muted-foreground whitespace-nowrap align-top">${n(s.time)}</td>
                    <td class="px-4 py-1.5 break-all">${n(s.text)}</td>
                </tr>`).join("")||'<tr><td class="px-4 py-3 text-muted-foreground">No requests yet.</td></tr>'}catch(t){console.error(t)}}r("#refresh").addEventListener("click",p);p();setInterval(p,5e3);
