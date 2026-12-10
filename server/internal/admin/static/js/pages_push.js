import"./main-CNTUPz0b.js";import{$ as a,a as r,e as s,b as d}from"./admin-BD4wnv9x.js";const i=e=>({high:"bg-rose-100 dark:bg-rose-900/30 text-rose-700 dark:text-rose-300",normal:"bg-emerald-100 dark:bg-emerald-900/30 text-emerald-700 dark:text-emerald-300"})[String(e).toLowerCase()]||"bg-muted/60 text-muted-foreground";async function o(){try{const e=await r("/notifications");a("#rows").innerHTML=e.length?e.map(t=>`
                <div class="grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm hover:bg-muted/30">
                    <div class="col-span-2 font-medium break-all">${s(t.type)}</div>
                    <div class="col-span-2 text-center">
                        <span class="inline-block px-2 py-0.5 rounded-full text-xs font-medium ${i(t.importance)}">${s(t.importance)}</span>
                    </div>
                    <div class="col-span-6 text-muted-foreground break-all">${s(t.content)}</div>
                    <div class="col-span-2 text-muted-foreground">${d(t.created)}</div>
                </div>`).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No notifications queued.</div>'}catch(e){a("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-rose-600">${s(e.message)}</div>`}}a("#refresh").addEventListener("click",o);o();
