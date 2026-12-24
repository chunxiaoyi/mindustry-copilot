const T=8;
const S=JSON.parse(String(Vars.dataDirectory.child("scn.json").readString()));
let me=Team.sharded, en=Team.crux, core=null, t0=0, ticks=0, on=false, done=false, last=-600, startN=0, startT=0, reached={};
function log(s){ print("LAB "+S.name+" | "+s); }
function turrets(){ let n=0; en.data().buildings.each(b=>{ if(b.block instanceof Turret) n++; }); return n; }
function mine(){ return Groups.unit.count(u=>u.team==me && !u.spawnedByCore); }
function waterSpot(cx,cy,x0,y0){ // nearest navigable tile to x0,y0 that connects by water to the target area
  let w=Vars.world.width(), h=Vars.world.height();
  let ok=(x,y)=>{ let t=Vars.world.tile(x,y); return t!=null && t.floor().isLiquid && !t.solid() && t.block()==Blocks.air; };
  let l=[]; for(let x=x0-60;x<x0+60;x+=2) for(let y=y0-60;y<y0+60;y+=2) if(ok(x,y)&&ok(x+3,y)&&ok(x-3,y)&&ok(x,y+3)&&ok(x,y-3)) l.push([x,y,(x-x0)*(x-x0)+(y-y0)*(y-y0)]);
  l.sort((a,b)=>a[2]-b[2]); return l;
}

function angleRoute(ty, from, goal){ // pick the straight run-in with the least fire, reach its start without being shot at
  let W=Vars.world.width(), D=dangerMap(ty), n=D.n, dg=D.d, at=(x,y)=>{ let a=Math.floor(x/4),b=Math.floor(y/4); return a<0||b<0||a>=n||b>=n?0:dg[a+b*n]; };
  let best=null, sp=ty.speed*60/T;
  for(let k=0;k<72;k++){ let a=k*Math.PI/36, cx=Math.cos(a), cy=Math.sin(a), cost=0, last=0; for(let r=0;r<W;r+=2){ let x=goal[0]+cx*r, y=goal[1]+cy*r; if(x<4||y<4||x>W-4||y>W-4) break; let v=at(x,y); if(v>0){ cost+=v*2/sp; last=r; } if(r-last>=10) break; if(r>110) break; }
    let e=[goal[0]+cx*(last+4), goal[1]+cy*(last+4)]; e=[Math.max(4,Math.min(W-4,e[0])),Math.max(4,Math.min(W-4,e[1]))];
    let tr=dij(ty,from,e,D,6); if(!tr) continue; let tot=cost+tr.dmg; if(best==null||tot<best.tot) best={tot:tot,run:cost,k:k,e:e,path:tr.path}; }
  // straighten the approach
  let seg=(p,q)=>{ let d=Math.hypot(q[0]-p[0],q[1]-p[1]), c=0; for(let r=0;r<=d;r+=2) c+=at(p[0]+(q[0]-p[0])*r/d,p[1]+(q[1]-p[1])*r/d)*2/sp; return c; };
  let P=best.path.concat([best.e]), o=[P[0]], i=0; while(i<P.length-1){ let j=P.length-1; for(;j>i+1;j--){ let c=0; for(let k=i;k<j;k++) c+=seg(P[k],P[k+1]); if(seg(P[i],P[j])<=c+1) break; } o.push(P[j]); i=j; }
  log("angle route "+ty.name+" from "+best.k*5+" deg, run-in fire "+Math.round(best.run)+", total "+Math.round(best.tot)+", straight there "+Math.round(seg(from,goal))+" : "+o.map(q=>Math.round(q[0])+","+Math.round(q[1])).join(" ")); return o; }
function dangerMap(ty){ let W=Vars.world.width(), C=4, n=Math.ceil(W/C), dang=new Array(n*n).fill(0), air=ty.flying;
  en.data().buildings.each(b=>{ if(!(b.block instanceof Turret)) return; if(air?!b.block.targetAir:!b.block.targetGround) return; let dps=0;
    if(b.block instanceof ItemTurret){ let a=b.hasAmmo()?b.peekAmmo():null; if(!a) return; dps=eff(a,ty)*b.block.shoot.shots*60/b.block.reload*a.reloadMultiplier; }
    else if(b.block.shootType) dps=eff(b.block.shootType,ty)*b.block.shoot.shots*60/b.block.reload; else return;
    dps=Math.min(dps,3000); let R=b.block.range/T+3, bx=b.tileX(), by=b.tileY();
    for(let gx=Math.max(0,Math.floor((bx-R)/C)); gx<=Math.min(n-1,Math.ceil((bx+R)/C)); gx++) for(let gy=Math.max(0,Math.floor((by-R)/C)); gy<=Math.min(n-1,Math.ceil((by+R)/C)); gy++) if(Math.hypot(gx*C+2-bx,gy*C+2-by)<=R) dang[gx+gy*n]+=dps; }); return {n:n,d:dang}; }
function eff(a,ty){ let ar=ty.armor, h=v=>v<=0?0:Math.max(v-ar,v*0.1), raw=a.damage+a.splashDamage; if(raw<=0) return a.estimateDPS(); let k=(h(a.damage)+h(a.splashDamage))/raw; let fr=a.fragBullet?a.fragBullets*(h(a.fragBullet.damage)+h(a.fragBullet.splashDamage))*0.4:0; return (a.damage+a.splashDamage)*k+fr; }
function dij(ty,from,goal,D,near){ let C=4,n=D.n,dang=D.d,dist=new Array(n*n).fill(1e18),prev=new Array(n*n).fill(-1),dn=new Array(n*n).fill(false),H=[]; let add=v=>{ let i=H.length; H.push(v); while(i>0){ let p=(i-1)>>1; if(H[p][0]<=v[0]) break; H[i]=H[p]; i=p; } H[i]=v; }, poll=()=>{ let r=H[0], v=H.pop(), n2=H.length; if(n2){ let i=0; for(;;){ let c=2*i+1; if(c>=n2) break; if(c+1<n2&&H[c+1][0]<H[c][0]) c++; if(H[c][0]>=v[0]) break; H[i]=H[c]; i=c; } H[i]=v; } return r; };
  if(!D.tree){ let sx=Math.floor(from[0]/C), sy=Math.floor(from[1]/C); dist[sx+sy*n]=0; add([0,sx+sy*n]); while(H.length){ let q=poll(), i=q[1]; if(dn[i]) continue; dn[i]=true; let x=i%n, y=Math.floor(i/n); for(let dx=-1;dx<=1;dx++) for(let dy=-1;dy<=1;dy++){ if(!dx&&!dy) continue; let a=x+dx,b=y+dy; if(a<0||b<0||a>=n||b>=n) continue; let j=a+b*n, c=dist[i]+Math.hypot(dx,dy)*(1+dang[j]*0.05); if(c<dist[j]){ dist[j]=c; prev[j]=i; add([c,j]); } } } D.tree={dist:dist,prev:prev}; }
  let e=Math.floor(goal[0]/C)+Math.floor(goal[1]/C)*n, p=[], dmg=0; for(let i=e;i>=0;i=D.tree.prev[i]){ p.push([(i%n)*C+2,Math.floor(i/n)*C+2]); dmg+=dang[i]*C/(ty.speed*60/T); } p.reverse(); return {path:p,dmg:dmg}; }
function safeRoute(ty, from, goal){ // least total damage, 4-tile grid
  let W=Vars.world.width(), C=4, n=Math.ceil(W/C), dang=new Array(n*n).fill(0), air=ty.flying;
  en.data().buildings.each(b=>{ if(!(b.block instanceof Turret)) return; if(air?!b.block.targetAir:!b.block.targetGround) return; let dps=0;
    if(b.block instanceof ItemTurret){ let a=b.hasAmmo()?b.peekAmmo():null; if(!a) return; dps=a.estimateDPS()*b.block.shoot.shots*60/b.block.reload*a.reloadMultiplier; }
    else if(b.block.shootType) dps=b.block.shootType.estimateDPS()*b.block.shoot.shots*60/b.block.reload; else return;
    dps=Math.min(dps,3000); let R=b.block.range/T+3, bx=b.tileX(), by=b.tileY();
    for(let gx=Math.max(0,Math.floor((bx-R)/C)); gx<=Math.min(n-1,Math.ceil((bx+R)/C)); gx++) for(let gy=Math.max(0,Math.floor((by-R)/C)); gy<=Math.min(n-1,Math.ceil((by+R)/C)); gy++) if(Math.hypot(gx*C+2-bx,gy*C+2-by)<=R) dang[gx+gy*n]+=dps; });
  let ok=(gx,gy)=>{ if(ty.flying||ty.allowLegStep) return true; let bad=0; for(let dx=0;dx<C;dx++) for(let dy=0;dy<C;dy++){ let t=Vars.world.tile(gx*C+dx,gy*C+dy); if(t==null||!t.floor().isLiquid||t.solid()) bad++; } return bad<=2; };
  let dist=new Array(n*n).fill(1e18), prev=new Array(n*n).fill(-1), done2=new Array(n*n).fill(false);
  let sx=Math.floor(from[0]/C), sy=Math.floor(from[1]/C), H=[], heap={isEmpty:()=>H.length==0, add:v=>{ let i=H.length; H.push(v); while(i>0){ let p=(i-1)>>1; if(H[p][0]<=v[0]) break; H[i]=H[p]; i=p; } H[i]=v; }, poll:()=>{ let r=H[0], v=H.pop(), n2=H.length; if(n2){ let i=0; for(;;){ let c=2*i+1; if(c>=n2) break; if(c+1<n2&&H[c+1][0]<H[c][0]) c++; if(H[c][0]>=v[0]) break; H[i]=H[c]; i=c; } H[i]=v; } return r; }};
  dist[sx+sy*n]=0; heap.add([0,sx+sy*n]); let rng=Math.max(0,(ty.maxRange/T)*0.85), end=-1, near=ty.name=="quad"||ty.name=="horizon"?4:rng;
  while(!heap.isEmpty()){ let q=heap.poll(), i=q[1]; if(done2[i]) continue; done2[i]=true; let x=i%n, y=Math.floor(i/n); if(Math.hypot(x*C+2-goal[0],y*C+2-goal[1])<=near){ end=i; break; }
    for(let dx=-1;dx<=1;dx++) for(let dy=-1;dy<=1;dy++){ if(!dx&&!dy) continue; let a=x+dx,b=y+dy; if(a<0||b<0||a>=n||b>=n||!ok(a,b)) continue; let j=a+b*n, c=dist[i]+Math.hypot(dx,dy)*(1+dang[j]*0.02); if(c<dist[j]){ dist[j]=c; prev[j]=i; heap.add([c,j]); } } }
  if(end<0) return null; let p=[]; for(let i=end;i>=0;i=prev[i]) p.push([ (i%n)*C+2, Math.floor(i/n)*C+2, dang[i]]); p.reverse();
  // drop collinear points
  let o=[p[0]]; for(let k=1;k<p.length-1;k++){ let a=p[k-1],b=p[k],c=p[k+1]; if((b[0]-a[0])!=(c[0]-b[0])||(b[1]-a[1])!=(c[1]-b[1])) o.push(b); } o.push(p[p.length-1]);
  let dmg=0; p.forEach(q=>dmg+=q[2]*C/(ty.speed*60/T)); log("route "+ty.name+" pts="+o.length+" expected damage="+Math.round(dmg)+" : "+o.map(q=>q[0]+","+q[1]).join(" ")); return o;
}
function go(){
  let r=Vars.state.rules; r.waves=S.waves||false; r.waveTimer=false; r.canGameOver=false; r.disableUnitCap=true;
  me.data().cores.each(c=>log("my core "+c.tileX()+","+c.tileY()));
  core=Vars.world.build(S.target[0],S.target[1]); if(!core){log("no core at target");return;}
  let from=S.from||[440,300]; 
  startT=turrets();
  let tgt=core, used=[]; Time.setDeltaProvider(()=>1);
  if(!S.keepFirst){ let c=Vars.world.build(382,177); let rm=[]; en.data().buildings.each(b=>{ if(b.dst(c)<75*T) rm.push(b); }); rm.forEach(b=>b.tile.remove()); startT=turrets(); }
  S.units.forEach(q=>{ let ty=Vars.content.unit(q[0]); let sp=from, spots=null; if(ty.naval){ let all=waterSpot(0,0,from[0],from[1]), gap=ty.hitSize/T*1.1; spots=[]; all.forEach(p=>{ if(spots.length<q[1] && used.every(o=>Math.hypot(o[0]-p[0],o[1]-p[1])>=gap)){ spots.push(p); used.push(p);} }); sp=spots[0]; }
    let via=S.via; if(S.route=='angle'){ via=angleRoute(ty,sp,S.target).slice(1); } else if(S.route=='safe'){ via=safeRoute(ty,sp,S.target); if(via) via=via.slice(1); }
    for(let i=0;i<q[1];i++){ let a=i*2.4, d=Math.sqrt(i)*ty.hitSize*0.9; let u=spots?ty.spawn(me,spots[i][0]*T,spots[i][1]*T):ty.spawn(me, sp[0]*T+Math.cos(a)*d, sp[1]*T+Math.sin(a)*d);
      if(S.item) u.addItem(Vars.content.item(S.item), ty.itemCapacity);
      if(S.boss) u.apply(StatusEffects.boss, 1e9);
      let ai=u.command(); 
      if(via){ let first=true; via.forEach(p=>{ let v=new Vec2(p[0]*T,p[1]*T); if(first){ ai.commandPosition(v); first=false; } else ai.commandQueue.add(v); }); ai.commandQueue.add(tgt);} else ai.commandTarget(tgt);
    } if(false) log("naval start "+sp);
  });
  startN=mine(); on=true; ticks=0; log("start units="+startN+" turrets="+startT+" core hp="+core.health+" dist="+Math.round(core.dst(from[0]*T,from[1]*T)/T));
}
function report(){ let ds=1e9; Groups.unit.each(u=>{ if(u.team==me&&!u.spawnedByCore){ let d=u.dst(core)/T; if(d<ds) ds=d; } }); log("t="+Math.round(ticks/60)+"s alive="+mine()+"/"+startN+" core="+Math.round(core.dead?0:core.health)+" turrets="+turrets()+"/"+startT+" nearest="+Math.round(ds)); }
Events.on(PlayEvent, e=>Time.runTask(60,()=>{ try{ go(); }catch(x){ log("ERR "+x+" "+x.stack); java.lang.System.exit(1); } }));
let inner=false;
Events.run(Trigger.update, ()=>{ if(inner||!on||done) return; inner=true;
  try{ for(let k=0;k<(S.mult||8)&&!done;k++){ Vars.logic.update(); ticks+=Time.delta;
    if(ticks-last>=(S.every||20)*60){ last=ticks; report(); }
    if(core.dead||!core.isValid()||mine()==0||ticks>S.limit*60){ done=true; report(); log("END "+(core.dead||!core.isValid()?"CORE DOWN":mine()==0?"WIPED":"TIMEOUT")+" t="+Math.round(ticks/60)+"s alive="+mine()+"/"+startN+" turrets left="+turrets()+"/"+startT);
      let ls={}; Groups.unit.each(u=>{ if(u.team==me&&!u.spawnedByCore) ls[u.type.name]=(ls[u.type.name]||0)+1;}); log("SURV "+JSON.stringify(ls));
      if(S.after&&core.dead){ } java.lang.System.exit(0); }
  } }catch(x){ log("ERR "+x+" "+x.stack); done=true; }
  inner=false;
});
