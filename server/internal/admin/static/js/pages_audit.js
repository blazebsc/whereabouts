import"./main-BLRuwVBO.js";import{$ as a,a as n,b as o,e as i,m as r}from"./admin-BD4wnv9x.js";async function s(){try{const t=await n("/audit");a("#rows").innerHTML=t.length?t.map(e=>`
                <div class="grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm hover:bg-muted/30">
                    <div class="col-span-2 text-muted-foreground">${o(e.time)}</div>
                    <div class="col-span-3 font-medium text-foreground">${i(e.op)}</div>
                    <div class="col-span-4 break-all text-muted-foreground">${r(e.target||"—")}</div>
                    <div class="col-span-3 break-all text-muted-foreground">${i(e.detail||"")}</div>
                </div>`).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No audit entries yet.</div>'}catch(t){a("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${i(t.message)}</div>`}}function d(){a("#refresh").addEventListener("click",s),s()}document.addEventListener("page:show",t=>{t.detail&&t.detail.path==="/admin/pages/audit.html"&&d()});d();
