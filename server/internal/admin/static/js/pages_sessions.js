import"./main-Ci-lluHu.js";import{$ as s,c as a,a as d,e as o,m as r,b as n}from"./admin-BD4wnv9x.js";async function i(){try{const e=await d("/sessions");s("#rows").innerHTML=e.length?e.map(t=>`
                <div class="grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm hover:bg-muted/30">
                    <div class="col-span-4 font-medium text-foreground break-all">${o(t.email||"(deleted account)")}</div>
                    <div class="col-span-5 break-all text-muted-foreground">${r(t.userId)}</div>
                    <div class="col-span-3 text-muted-foreground">${n(t.expiry)}</div>
                </div>`).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No active sessions.</div>'}catch(e){s("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${o(e.message)}</div>`}}s("#revoke-all").addEventListener("click",()=>{a("/sessions/revoke",{},"Revoke EVERY session (logs out all devices)",i)});s("#refresh").addEventListener("click",i);i();
