import"./main-CNTUPz0b.js";import{$ as e,a as n,f as l,b as u,e as a}from"./admin-BD4wnv9x.js";const p=[["users","Accounts","ri-user-line"],["groups","Groups","ri-team-line"],["sessions","Sessions","ri-smartphone-line"],["timed_shares","Timed shares","ri-share-forward-line"],["push_notifications","Push queue","ri-notification-3-line"]];function m(r,s,o,t){return`
        <div class="bg-card border border-border rounded-xl p-5">
            <div class="flex items-center justify-between mb-2">
                <p class="text-sm text-muted-foreground">${s}</p>
                <i class="${o} text-muted-foreground"></i>
            </div>
            <span class="text-3xl font-bold text-foreground">${t}</span>
        </div>`}async function i(){try{const[r,s,o]=await Promise.all([n("/stats"),n("/health"),n("/log")]);e("#cards").innerHTML=p.map(([t,d,c])=>m(t,d,c,r[t]??0)).join(""),e("#h-version").textContent=s.version||"—",e("#h-uptime").textContent=s.uptime||"—",e("#h-db").textContent=l(s.dbBytes??0),e("#h-now").textContent=u(s.now),e("#log").innerHTML=(o||[]).map(t=>`
                <tr class="hover:bg-muted/30">
                    <td class="px-4 py-1.5 text-muted-foreground whitespace-nowrap align-top">${a(t.time)}</td>
                    <td class="px-4 py-1.5 break-all">${a(t.text)}</td>
                </tr>`).join("")||'<tr><td class="px-4 py-3 text-muted-foreground">No requests yet.</td></tr>'}catch(r){console.error(r)}}e("#refresh").addEventListener("click",i);i();
