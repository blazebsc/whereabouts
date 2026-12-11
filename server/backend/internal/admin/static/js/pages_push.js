import"./main-CPUQyglE.js";import{$ as i,a as d,e as s,b as n}from"./admin-BD4wnv9x.js";const c=t=>({high:"bg-destructive/10 text-destructive",normal:"bg-success/10 text-success"})[String(t).toLowerCase()]||"bg-muted/60 text-muted-foreground";async function a(){try{const t=await d("/notifications");i("#rows").innerHTML=t.length?t.map(e=>`
                <div class="grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm hover:bg-muted/30">
                    <div class="col-span-2 font-medium break-all">${s(e.type)}</div>
                    <div class="col-span-2 text-center">
                        <span class="inline-block px-2 py-0.5 rounded-full text-xs font-medium ${c(e.importance)}">${s(e.importance)}</span>
                    </div>
                    <div class="col-span-6 text-muted-foreground break-all">${s(e.content)}</div>
                    <div class="col-span-2 text-muted-foreground">${n(e.created)}</div>
                </div>`).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No notifications queued.</div>'}catch(t){i("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${s(t.message)}</div>`}}function o(){i("#refresh").addEventListener("click",a),a()}document.addEventListener("page:show",t=>{t.detail&&t.detail.path==="/admin/pages/push.html"&&o()});o();
