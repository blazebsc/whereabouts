import"./main-Ci-lluHu.js";import{$ as s,c as r,a as c,m as d,b as o,e as a}from"./admin-BD4wnv9x.js";async function i(){try{const t=await c("/shares");s("#rows").innerHTML=t.length?t.map(e=>`
                <div class="grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm hover:bg-muted/30">
                    <div class="col-span-4 break-all">${d(e.id)}</div>
                    <div class="col-span-3 break-all text-muted-foreground">${d(e.owner)}</div>
                    <div class="col-span-3 text-muted-foreground">${o(e.expiresAt)}</div>
                    <div class="col-span-2 text-right">
                        <span class="inline-block mr-2 px-2 py-0.5 rounded-full text-xs font-medium ${e.expired?"bg-muted/60 text-muted-foreground":"bg-success/10 text-success"}">${e.expired?"expired":"active"}</span>
                        <button class="act-delete px-2 py-1 text-xs font-medium rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 transition-colors" data-id="${a(e.id)}">
                            <i class="ri-delete-bin-line"></i>
                        </button>
                    </div>
                </div>`).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No timed shares.</div>'}catch(t){s("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${a(t.message)}</div>`}}s("#rows").addEventListener("click",t=>{const e=t.target.closest(".act-delete");e&&r("/shares/delete",{id:e.dataset.id},"Delete this share",i)});s("#refresh").addEventListener("click",i);i();
