// Fetches the map tiles for the rain map and keeps only what rainmap.json draws. Run in the project folder: node tools/map/strip.js app/src/main/assets/map
const fs=require('fs'),zlib=require('zlib'),out=process.argv[2];fs.mkdirSync(out,{recursive:true});
function rd(b){const r=[];let p=0;const v=()=>{let s=1,x=0,c;do{c=b[p++];x+=(c&127)*s;s*=128}while(c&128);return x};while(p<b.length){const t=v(),f=Math.floor(t/8),w=t%8;if(w==0){const a=p;const n=v();r.push([f,w,n,b.subarray(a,p)])}else if(w==2){const n=v();r.push([f,w,b.subarray(p,p+n)]);p+=n}else if(w==5){r.push([f,w,b.subarray(p,p+4)]);p+=4}else if(w==1){r.push([f,w,b.subarray(p,p+8)]);p+=8}else throw w}return r}
const vi=n=>{const a=[];do{let c=n%128;n=Math.floor(n/128);a.push(n?c|128:c)}while(n);return Buffer.from(a)};
const F=(f,w,x)=>w==0?Buffer.concat([vi(f*8),vi(x)]):w==2?Buffer.concat([vi(f*8+2),vi(x.length),x]):Buffer.concat([vi(f*8+w),x]);
const pk=b=>{const r=[];let p=0;while(p<b.length){let s=1,x=0,c;do{c=b[p++];x+=(c&127)*s;s*=128}while(c&128);r.push(x)}return r};
const val=b=>{const[f,w,x]=rd(b)[0];return f==1?x.toString():f==2?x.readFloatLE():f==3?x.readDoubleLE():f==6?(x%2?-(x+1)/2:x/2):x};
const keep={landcover:[()=>true,['class'],0],landuse:[t=>t.class=='residential',['class'],0],water:[()=>true,[],0],waterway:[()=>true,[],8],
transportation:[(t,z)=>t.class=='motorway'||(z>=8&&/^(primary|trunk)$/.test(t.class)),['class'],5],
boundary:[t=>t.maritime!=1&&(t.admin_level==2||t.admin_level==4),['admin_level','maritime'],0],
transportation_name:[t=>t.class=='motorway'&&t.ref&&t.ref.length<=4,['class','ref'],7],place:[(t,z)=>t.class=='city'||(z>=8&&t.class=='town'),['class','name:latin','name','rank'],5]};
const style=JSON.parse(fs.readFileSync('app/src/main/assets/rainmap.json'));const cov=new Set();for(const l of style.layers)if(l['source-layer']=='landcover')cov.add(JSON.stringify(l.filter));if(!process.argv[3])console.log('landcover filters',[...cov]);
function strip(b,z){const res=[];for(const [f,,lb] of rd(b)){if(f!=3)continue;const L=rd(lb);const name=L.find(x=>x[0]==1)[2].toString(),k=keep[name];if(!k||z<k[2])continue;const keys=L.filter(x=>x[0]==3).map(x=>x[2].toString()),vals=L.filter(x=>x[0]==4).map(x=>x[2]);const nk=[],nv=[],vm=new Map(),o=[];
for(const x of L.filter(x=>x[0]==2)){const ft=rd(x[2]);const tg=pk(ft.find(y=>y[0]==2)?.[2]??Buffer.alloc(0));const t={};const raw={};for(let i=0;i<tg.length;i+=2){const n=keys[tg[i]];raw[n]=vals[tg[i+1]];if(k[1].includes(n))t[n]=val(vals[tg[i+1]])}
if(name=='landcover'&&t.class!='wood')continue;if(!k[0](t,z))continue;const nt=[];for(const n of k[1]){if(!(n in raw))continue;if(n=='name'&&'name:latin' in raw)continue;let a=nk.indexOf(n);if(a<0)a=nk.push(n)-1;const h=raw[n].toString('hex');if(!vm.has(h)){vm.set(h,nv.length);nv.push(raw[n])}nt.push(vi(a),vi(vm.get(h)))}
const p=[];if(nt.length)p.push(F(2,2,Buffer.concat(nt)));p.push(F(3,0,ft.find(y=>y[0]==3)[2]),F(4,2,ft.find(y=>y[0]==4)[2]));o.push(F(2,2,Buffer.concat(p)))}
if(!o.length)continue;const ext=L.find(x=>x[0]==5)?.[2]??4096,ver=L.find(x=>x[0]==15)?.[2]??2;res.push(F(3,2,Buffer.concat([F(15,0,ver),F(1,2,Buffer.from(name)),...o,...nk.map(n=>F(3,2,Buffer.from(n))),...nv.map(v=>F(4,2,v)),F(5,0,ext)])))}return Buffer.concat(res)}
const X=(lon,z)=>Math.floor((lon+180)/360*2**z),Y=(lat,z)=>{const r=lat*Math.PI/180;return Math.floor((1-Math.log(Math.tan(r)+1/Math.cos(r))/Math.PI)/2*2**z)};
(async()=>{const u=(await(await fetch('https://tiles.openfreemap.org/planet',{headers:{'User-Agent':'Android'}})).json()).tiles[0];
const box={4:[-12,62,22,42],5:[-10,60,19,45],6:[-5,57,14,47],7:[-1,55.5,10.5,49],8:[2.2,53.9,7.6,49.3]};
for(const z in box){const[w,n,e,s]=box[z];const L=[];for(let x=X(w,z);x<=X(e,z);x++)for(let y=Y(n,z);y<=Y(s,z);y++)L.push([x,y]);let raw=0,gz=0,mx=0;const by={};
while(L.length)await Promise.all(L.splice(0,12).map(async([x,y])=>{const r=await fetch(u.replace('{z}',z).replace('{x}',x).replace('{y}',y),{headers:{'User-Agent':'Android'}});if(!r.ok)throw r.status;let b=Buffer.from(await r.arrayBuffer());if(b[0]==31)b=zlib.gunzipSync(b);const c=strip(b,+z);for(const[f,,l] of rd(c)){const n=rd(l).find(q=>q[0]==1)[2].toString();by[n]=(by[n]||0)+l.length}fs.writeFileSync(`${out}/${z}-${x}-${y}`,c);raw+=b.length;const g=zlib.deflateSync(c).length;gz+=g;mx=Math.max(mx,c.length)}));
console.log('z',z,'raw KB',raw>>10,'-> deflated KB',gz>>10,'max plain',mx>>10,JSON.stringify(Object.fromEntries(Object.entries(by).map(([k,v])=>[k,v>>10]))))}})()
