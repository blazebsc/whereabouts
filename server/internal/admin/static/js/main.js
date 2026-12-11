import"./main-DsLNlQ60.js";import{$ as r,a as d,f as b,b as v,e as i}from"./admin-BD4wnv9x.js";const y=[["users","Accounts","ri-user-line"],["groups","Groups","ri-team-line"],["sessions","Sessions","ri-smartphone-line"],["timed_shares","Timed shares","ri-share-forward-line"],["push_notifications","Push queue","ri-notification-3-line"]];function $(t,e,n){return`
        <div class="bg-card border border-border rounded-xl p-5">
            <div class="flex items-center justify-between mb-2">
                <p class="text-sm text-muted-foreground">${t}</p>
                <i class="${e} text-muted-foreground"></i>
            </div>
            <span class="text-3xl font-bold text-foreground">${n}</span>
        </div>`}const l=t=>t.replace(/has([A-Z])/g,"Has $1").replace(/([a-z])([A-Z])/g,"$1 $2").replace(/([A-Z])([A-Z][a-z])/g,"$1 $2").replace(/^./,e=>e.toUpperCase());function j(t){r("#cfg-badges").innerHTML=["emailEnabled","registrationOpen","maintenanceMode"].map(e=>`<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-medium border ${t[e]?"bg-success/10 border-success/30 text-success":"bg-muted/40 border-border text-muted-foreground"}">${l(e)}: ${t[e]?"on":"off"}</span>`).join(""),r("#cfg-values").innerHTML=[["sessionTTLDays",e=>e+" days"],["maxShareHours",e=>e+" h"],["historyUploadJitter",e=>e+" %"],["bulkLocationApiThreshold",e=>e],["planGracePeriodFallbackSeconds",e=>e+" s"],["defaultPremiumPlan",i],["requestLogLines",e=>e+" (restart)"],["photonURL",i],["mapTilerToken",e=>e?i(e):'<span class="text-muted-foreground">not set</span>']].map(([e,n])=>`
            <div class="flex items-center justify-between gap-4">
                <span class="text-muted-foreground">${l(e)}</span>
                <span class="font-medium text-right break-all normal-case font-mono text-xs">${n(t[e])}</span>
            </div>`).join(""),r("#cfg-plans").innerHTML=(t.plans||[]).map(e=>{const n=Object.entries(e).filter(([s])=>s.endsWith("Limit")),o=Object.entries(e).filter(([s])=>s.startsWith("has"));return`
            <div class="bg-card border border-border rounded-xl p-5">
                <div class="flex items-center justify-between mb-3">
                    <span class="font-semibold text-foreground">${i(e.planType||"plan")}</span>
                    <span class="text-xs px-2 py-0.5 rounded-full bg-primary/10 text-primary font-medium">plan</span>
                </div>
                <div class="grid grid-cols-2 sm:grid-cols-3 gap-x-4 gap-y-1.5 text-sm mb-3">
                    ${n.map(([s,a])=>`
                    <div class="flex items-center justify-between gap-2">
                        <span class="text-muted-foreground">${l(s)}</span>
                        <span class="font-medium">${i(a)}</span>
                    </div>`).join("")}
                </div>
                <div class="flex flex-wrap gap-2">
                    ${o.map(([s,a])=>`
                    <span class="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-xs font-medium ${a?"bg-success/10 text-success":"bg-muted/40 text-muted-foreground line-through"}">${i(l(s).replace(/^Has /,""))}</span>`).join("")}
                </div>
            </div>`}).join("")||'<div class="bg-card border border-border rounded-xl p-5 text-sm text-muted-foreground">No plans configured.</div>'}let c=null;function w(){if(!c)return"—";let t=Math.max(0,Math.floor((Date.now()-new Date(c).getTime())/1e3));const e=Math.floor(t/86400);t%=86400;const n=Math.floor(t/3600);t%=3600;const o=Math.floor(t/60);t%=60;const s=[];return e&&s.push(e+"d"),n&&s.push(n+"h"),o&&s.push(o+"m"),s.push(t+"s"),s.slice(-3).join("")}let f="",p=null,u=null;async function m(){if(r("#cards")&&!document.hidden)try{const[t,e,n,o]=await Promise.all([d("/stats"),d("/health"),d("/config"),d("/log")]);e.startedAt&&(c=e.startedAt);const s=JSON.stringify([t,e,n,o]);if(s===f)return;f=s,r("#cards").innerHTML=y.map(([a,g,h])=>$(g,h,t[a]??0)).join(""),r("#h-version").textContent=e.version||"—",r("#h-db").textContent=b(e.dbBytes??0),r("#h-now").textContent=v(e.now),j(n),r("#log").innerHTML=(o||[]).map(a=>`
                <tr class="hover:bg-muted/30">
                    <td class="px-4 py-1.5 text-muted-foreground whitespace-nowrap align-top">${i(a.time)}</td>
                    <td class="px-4 py-1.5 break-all">${i(a.text)}</td>
                </tr>`).join("")||'<tr><td class="px-4 py-3 text-muted-foreground">No requests yet.</td></tr>'}catch(t){console.error(t)}}function x(){p&&clearInterval(p),u&&clearInterval(u),f="",c=null,r("#refresh").addEventListener("click",m),m(),p=setInterval(()=>{const t=r("#h-uptime");t&&(t.textContent=w())},1e3),u=setInterval(m,5e3)}document.addEventListener("page:show",t=>{t.detail&&t.detail.path==="/admin/"&&x()});x();
