import"./main-CPUQyglE.js";import{$ as s,c as n,a as o,m as d,b as c,e as a}from"./admin-BD4wnv9x.js";async function i(){try{const e=await o("/shares");s("#rows").innerHTML=e.length?e.map(t=>`
                <div class="grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm hover:bg-muted/30">
                    <div class="col-span-4 break-all">${d(t.id)}</div>
                    <div class="col-span-3 break-all text-muted-foreground">${d(t.owner)}</div>
                    <div class="col-span-3 text-muted-foreground">${c(t.expiresAt)}</div>
                    <div class="col-span-2 text-right">
                        <span class="inline-block mr-2 px-2 py-0.5 rounded-full text-xs font-medium ${t.expired?"bg-muted/60 text-muted-foreground":"bg-success/10 text-success"}">${t.expired?"expired":"active"}</span>
                        <button class="act-delete px-2 py-1 text-xs font-medium rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 transition-colors" data-id="${a(t.id)}">
                            <i class="ri-delete-bin-line"></i>
                        </button>
                    </div>
                </div>`).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No timed shares.</div>'}catch(e){s("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${a(e.message)}</div>`}}function r(){s("#rows").addEventListener("click",e=>{const t=e.target.closest(".act-delete");t&&n("/shares/delete",{id:t.dataset.id},"Delete this share",i)}),s("#refresh").addEventListener("click",i),i()}document.addEventListener("page:show",e=>{e.detail&&e.detail.path==="/admin/pages/shares.html"&&r()});r();
