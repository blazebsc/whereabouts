import"./main-Ci-lluHu.js";import{$ as i,a,e as s,b as c}from"./admin-BD4wnv9x.js";const d=e=>({high:"bg-destructive/10 text-destructive",normal:"bg-success/10 text-success"})[String(e).toLowerCase()]||"bg-muted/60 text-muted-foreground";async function o(){try{const e=await a("/notifications");i("#rows").innerHTML=e.length?e.map(t=>`
                <div class="grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm hover:bg-muted/30">
                    <div class="col-span-2 font-medium break-all">${s(t.type)}</div>
                    <div class="col-span-2 text-center">
                        <span class="inline-block px-2 py-0.5 rounded-full text-xs font-medium ${d(t.importance)}">${s(t.importance)}</span>
                    </div>
                    <div class="col-span-6 text-muted-foreground break-all">${s(t.content)}</div>
                    <div class="col-span-2 text-muted-foreground">${c(t.created)}</div>
                </div>`).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No notifications queued.</div>'}catch(e){i("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${s(e.message)}</div>`}}i("#refresh").addEventListener("click",o);o();
