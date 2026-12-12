package com.annhonii.browser

/**
 * Built-in pages that live in a normal tab (about:downloads, about:history). They are plain HTML drawn in the
 * app's design system; actions go back to the app through bro:// links, which MainActivity only accepts while
 * the current page really is one of these (so no website can use them).
 */
object SpecialPages {
    const val DOWNLOADS = "about:downloads"
    const val HISTORY = "about:history"

    fun isSpecial(u: String?) = u == DOWNLOADS || u == HISTORY

    fun title(u: String?) = when (u) {
        DOWNLOADS -> "Downloads"
        HISTORY -> "History"
        else -> ""
    }

    private fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)

    private fun vars() = ":root{--bg:${hex(Ds.surface)};--grp:${hex(Ds.surface)};" +
            "--cell:${hex(Ds.surfaceContainerHigh)};--fill:${hex(Ds.surfaceContainerHighest)};--bar:${hex(Ds.surfaceContainer)};" +
            "--label:${hex(Ds.onSurface)};--label2:${hex(Ds.onSurfaceVariant)};--label3:${hex(Ds.outline)};" +
            "--sep:${hex(Ds.outlineVariant)};--tint:${hex(Ds.primary)};--pc:${hex(Ds.primaryContainer)};" +
            "--opc:${hex(Ds.onPrimaryContainer)};--err:${hex(Ds.error)};--errc:${hex(Ds.errorContainer)};" +
            "--on:${hex(Ds.onPrimary)}}"

    private const val CSS = """
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;background:var(--grp);color:var(--label);font-family:-apple-system,'SF Pro Text',Roboto,sans-serif;-webkit-user-select:none;user-select:none}
body{padding-bottom:90px}
header{position:sticky;top:0;z-index:5;background:var(--grp);padding:14px 16px 6px;display:flex;align-items:center}
h1{font-size:32px;font-weight:400;margin:0;flex:1}
.tb{font-size:15px;font-weight:500;color:var(--tint);padding:10px 14px;margin-left:4px;border-radius:20px}
.tb:active{background:var(--fill)}
.card{margin:8px 16px}
.card .row{background:var(--cell);margin-bottom:2px;border-radius:5px}
.card .row:first-child{border-radius:22px 22px 5px 5px}
.card .row:last-child{border-radius:5px 5px 22px 22px;margin-bottom:0}
.card .row:only-child{border-radius:22px}
.day{font-size:14px;font-weight:500;color:var(--tint);margin:20px 28px 0}
.row{display:flex;align-items:center;padding:10px 16px;min-height:68px;position:relative;transition:background .15s}
.card .row:active{background:var(--fill)}
.chk{width:0;overflow:hidden;flex:none;transition:width .3s cubic-bezier(.2,.9,.25,1)}
.selecting .chk{width:34px}
.chk i{display:block;width:22px;height:22px;border-radius:50%;border:2px solid var(--label3);margin-right:12px;transition:background .15s,border-color .15s}
.row.on .chk i{background:var(--tint);border-color:var(--tint)}
.row.on .chk i:after{content:'';display:block;width:5px;height:10px;border:solid var(--on);border-width:0 2px 2px 0;transform:rotate(45deg);margin:1px 0 0 6px}
.ico{width:40px;height:40px;border-radius:50%;background:var(--pc);color:var(--opc);display:flex;align-items:center;justify-content:center;font-weight:500;font-size:12px;margin-right:16px;flex:none}
.mid{flex:1;min-width:0}
.name{font-size:16px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.sub{font-size:13px;color:var(--label2);margin-top:2px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.prog{height:4px;background:var(--fill);border-radius:2px;margin-top:8px;overflow:hidden}
.row .prog{background:var(--sep)}
.prog i{display:block;height:100%;width:0;background:var(--tint);transition:width .6s linear}
.btns{display:flex;flex:none;margin-left:6px}
.btn{font-size:15px;color:var(--tint);padding:8px 7px}
.btn:active{opacity:.45}
.empty{text-align:center;color:var(--label2);padding:70px 24px;font-size:16px}
.search{margin:6px 16px 4px}
.search input{width:100%;height:52px;border:0;outline:0;border-radius:28px;background:var(--cell);color:var(--label);font-size:16px;padding:0 22px}
.search input::placeholder{color:var(--label2)}
.bar{position:fixed;left:0;right:0;bottom:0;background:var(--bar);border-radius:28px 28px 0 0;display:flex;justify-content:space-around;padding:10px 8px 16px;transform:translateY(110%);transition:transform .38s cubic-bezier(.2,.9,.25,1)}
.selecting .bar{transform:none}
.bar div{font-size:15px;font-weight:500;color:var(--tint);padding:12px 20px;border-radius:24px}
.bar div:active{background:var(--fill)}
.bar .del{color:var(--err)}
.dis{opacity:.35;pointer-events:none}
.hide{display:none}
"""

    private const val COMMON_JS = """
var selecting=false,sel={},lp=false,cnt=0;
function g(i){return document.getElementById(i)}
function go(h,op,extra){location.href='bro://'+h+'?op='+op+'&t='+Date.now()+(extra||'')}
function fm(b){if(b>=1073741824)return(b/1073741824).toFixed(2)+' GB';if(b>=1048576)return(b/1048576).toFixed(1)+' MB';if(b>=1024)return Math.round(b/1024)+' KB';return b+' B'}
function setSel(on){selecting=on;document.body.classList.toggle('selecting',on);if(!on)sel={};paint()}
function exitSel(){setSel(false)}
function tog(id){if(sel[id])delete sel[id];else sel[id]=1;paint()}
function ids(){var a=[];for(var k in sel)a.push(k);return a}
function paint(){
 var rs=document.querySelectorAll('.row');cnt=0;
 for(var i=0;i<rs.length;i++){var on=!!sel[rs[i]._id];rs[i].classList.toggle('on',on);if(on)cnt++}
 g('sb').textContent='Done';g('sb').classList.toggle('hide',!selecting);
 g('all').classList.toggle('hide',!selecting);
 g('ttl').textContent=selecting?(cnt?cnt+' selected':'Select items'):TITLE;
 var b=document.querySelectorAll('.bar div');for(var j=0;j<b.length;j++)b[j].classList.toggle('dis',!cnt);
 if(window.onPaint)onPaint()}
function selBtn(){setSel(!selecting)}
function allBtn(){var rs=document.querySelectorAll('.row'),every=true;
 for(var i=0;i<rs.length;i++)if(!sel[rs[i]._id])every=false;
 sel={};if(!every)for(var j=0;j<rs.length;j++)sel[rs[j]._id]=1;paint()}
function hook(r,onTap){
 var t=null;
 r.addEventListener('touchstart',function(){lp=false;t=setTimeout(function(){lp=true;if(!selecting)setSel(true);tog(r._id)},450)},{passive:true});
 var c=function(){clearTimeout(t)};
 r.addEventListener('touchmove',c,{passive:true});r.addEventListener('touchend',c);r.addEventListener('touchcancel',c);
 r.onclick=function(){if(lp){lp=false;return}if(selecting)tog(r._id);else onTap()}}
"""

    fun html(url: String, incognito: Boolean): String = when (url) {
        DOWNLOADS -> downloads()
        else -> history(incognito)
    }

    private fun head(title: String) = "<!doctype html><html><head><meta charset=utf-8><title>$title</title>" +
            "<meta name=viewport content=\"width=device-width,initial-scale=1\"><style>${vars()}$CSS</style></head><body>"

    private fun downloads() = head("Downloads") + """
<header><h1 id=ttl>Downloads</h1><span id=all class="tb hide" onclick="allBtn()">All</span><span id=sb class="tb hide" onclick="selBtn()">Done</span></header>
<div id=list class=card></div>
<div id=empty class=empty>No downloads yet</div>
<div class=bar><div onclick="act('pause')">Pause</div><div onclick="act('resume')">Resume</div><div class=del onclick="act('delete')">Delete</div></div>
<script>
var TITLE='Downloads',rows={},data={};
$COMMON_JS
function ext(n){var i=n.lastIndexOf('.');return i>0&&n.length-i<=5?n.substring(i+1).toUpperCase():'FILE'}
function stateText(d){
 var p=d.total>0?Math.floor(d.done*100/d.total)+'%':fm(d.done),sz=d.total>0?fm(d.done)+' / '+fm(d.total):fm(d.done);
 if(d.state==0)return d.paused?'Paused · '+p+' · '+sz:p+' · '+fm(d.speed)+'/s · '+sz+(d.conns>1?' · '+d.conns+' connections':'');
 if(d.state==1)return 'Done · '+fm(d.done);
 return d.state==2?'Failed':'Cancelled'}
function mk(){
 var r=document.createElement('div');r.className='row';
 r.innerHTML='<div class=chk><i></i></div><div class=ico></div><div class=mid><div class=name></div><div class=sub></div><div class=prog><i></i></div></div><div class=btns></div>';
 hook(r,function(){var d=data[r._id];if(d&&d.state==1)go('dl','open','&ids='+d.id)});
 return r}
function upd(r,d){
 r._id=d.id;data[d.id]=d;
 r.querySelector('.ico').textContent=ext(d.name);
 var ic=r.querySelector('.ico');ic.style.background=d.state>=2?'var(--errc)':'var(--pc)';ic.style.color=d.state>=2?'var(--err)':'var(--opc)';
 r.querySelector('.name').textContent=d.name;
 r.querySelector('.sub').textContent=stateText(d);
 var pr=r.querySelector('.prog');pr.style.display=d.state==0?'block':'none';
 pr.firstChild.style.width=(d.total>0?Math.min(100,d.done*100/d.total):0)+'%';
 var b='';
 if(d.state==0){if(d.canPause)b+='<span class=btn data-a='+(d.paused?'resume':'pause')+'>'+(d.paused?'Resume':'Pause')+'</span>';b+='<span class=btn data-a=cancel>Cancel</span>'}
 if(r._b!==b){r._b=b;var bt=r.querySelector('.btns');bt.innerHTML=b;
  var sp=bt.querySelectorAll('.btn');for(var i=0;i<sp.length;i++)(function(s){s.onclick=function(e){e.stopPropagation();go('dl',s.getAttribute('data-a'),'&ids='+d.id)}})(sp[i])}}
function render(j){
 var arr=JSON.parse(j),seen={},L=g('list');
 for(var i=0;i<arr.length;i++){var d=arr[i];seen[d.id]=1;var r=rows[d.id];if(!r){r=mk();rows[d.id]=r}upd(r,d);
  if(L.children[i]!==r)L.insertBefore(r,L.children[i]||null)}
 for(var k in rows)if(!seen[k]){rows[k].remove();delete rows[k];delete data[k];delete sel[k]}
 g('empty').style.display=arr.length?'none':'block';L.style.display=arr.length?'block':'none';
 if(!arr.length&&selecting)setSel(false);else paint()}
function act(op){if(!cnt)return;go('dl',op,'&ids='+ids().join(','))}
</script></body></html>"""

    private fun history(incognito: Boolean) = head("History") + """
<header><h1 id=ttl>History</h1><span id=all class="tb hide" onclick="allBtn()">All</span><span id=clr class=tb onclick="go('hist','clear')">Clear</span><span id=sb class="tb hide" onclick="selBtn()">Done</span></header>
<div class=search><input id=q type=search placeholder="Search history" autocomplete=off></div>
<div id=list></div>
<div id=more class="tb hide" style="text-align:center;margin:12px 0" onclick="more()">Show more</div>
<div id=empty class=empty>${if (incognito) "History isn’t saved in incognito" else "No history yet"}</div>
<div class=bar><div class=del onclick="delSel()">Delete</div></div>
<script>
var TITLE='History',last=0,cur=null,lastDay='',INC=${if (incognito) "true" else "false"};
$COMMON_JS
function onPaint(){g('clr').classList.toggle('hide',selecting)}
function dayLabel(ts){
 var d=new Date(ts),n=new Date(),a=new Date(d.getFullYear(),d.getMonth(),d.getDate()).getTime(),b=new Date(n.getFullYear(),n.getMonth(),n.getDate()).getTime();
 if(a==b)return 'Today';if(b-a==86400000)return 'Yesterday';
 return d.toLocaleDateString(undefined,{weekday:'long',day:'numeric',month:'short'})}
function hostOf(u){try{return new URL(u).hostname.replace(/^www\./,'')}catch(e){return u}}
function hist(j,append){
 var o=JSON.parse(j),L=g('list');
 if(!append){L.innerHTML='';lastDay='';cur=null;sel={}}
 o.items.forEach(function(e){
  var dl=dayLabel(e.ts);
  if(dl!==lastDay){lastDay=dl;var h=document.createElement('div');h.className='day';h.textContent=dl;L.appendChild(h);cur=document.createElement('div');cur.className='card';L.appendChild(cur)}
  var r=document.createElement('div');r.className='row';r._id=e.u;
  var host=hostOf(e.u);
  r.innerHTML='<div class=chk><i></i></div><div class=ico></div><div class=mid><div class=name></div><div class=sub></div></div>';
  r.querySelector('.ico').textContent=(host.charAt(0)||'?').toUpperCase();
  r.querySelector('.name').textContent=e.t||host;
  r.querySelector('.sub').textContent=host+' · '+new Date(e.ts).toLocaleTimeString([],{hour:'numeric',minute:'2-digit'});
  hook(r,function(){location.href=e.u});
  cur.appendChild(r);last=e.ts});
 g('more').classList.toggle('hide',!o.more);
 var empty=!L.children.length;g('empty').style.display=empty?'block':'none';
 g('empty').textContent=INC?'History isn’t saved in incognito':(g('q').value?'No matches':'No history yet');
 paint()}
function load(append){go('hist','load','&q='+encodeURIComponent(g('q').value)+'&before='+(append?last:0)+'&append='+(append?1:0))}
function more(){load(true)}
var tmr=null;g('q').addEventListener('input',function(){clearTimeout(tmr);tmr=setTimeout(function(){load(false)},250)});
function delSel(){
 if(!cnt)return;var a=ids();
 go('hist','delete','&d='+encodeURIComponent(JSON.stringify(a)));
 var rs=document.querySelectorAll('.row');
 for(var i=0;i<rs.length;i++)if(sel[rs[i]._id]){var c=rs[i].parentNode;rs[i].remove();if(!c.children.length){var p=c.previousSibling;c.remove();if(p&&p.className=='day')p.remove()}}
 setSel(false);
 if(!g('list').children.length){g('empty').style.display='block'}}
</script></body></html>"""
}
