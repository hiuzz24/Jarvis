package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.microsoft.playwright.*;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.SurfacePointerProtocol;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.*;

/** Generic trusted registration of owned pages. No model-supplied URL, selector or attachment API.
 * Registration/execution/close must run on one owning thread; cancelActive may run on Stop thread.
 * Snapshot content is external data. Product provisioning must supply ongoing scope/privacy consent.
 */
public final class ManagedSurfaceTools implements AutoCloseable {
 private static final com.fasterxml.jackson.databind.ObjectMapper JSON=AgentProtocol.mapper();
 private record Ref(ElementHandle element,String name,String kind,double x,double y,double width,double height){}
 private record Snapshot(String id,long epoch,long document,String url,int width,int height,long at,Map<String,Ref> refs){}
 private static final class Surface {
  final Supplier<Page> factory; final BooleanSupplier authorized;final Runnable cleanup;
  final AtomicLong epoch=new AtomicLong(1),document=new AtomicLong();Page page;Snapshot snapshot;
  Surface(Supplier<Page> factory,BooleanSupplier authorized,Runnable cleanup){this.factory=factory;this.authorized=authorized;this.cleanup=cleanup;}
  Page page(){if(page==null){page=factory.get();page.onFrameNavigated(f->{if(f==page.mainFrame()){epoch.incrementAndGet();document.incrementAndGet();}});}return page;}
 }
 private final Map<String,Surface> surfaces=new LinkedHashMap<>();
 private final Set<String> usedPermits=new HashSet<>();
 private volatile IsolatedSurfacePointer active;
 public void register(String id,Supplier<Page> factory,BooleanSupplier authorized,Runnable cleanup){
  if(!id.matches("srf_[0-9a-f]{16}")||surfaces.size()>=4||surfaces.containsKey(id))throw new IllegalArgumentException("Invalid or duplicate owned surface");
  surfaces.put(id,new Surface(Objects.requireNonNull(factory),Objects.requireNonNull(authorized),Objects.requireNonNull(cleanup)));
 }
 public void cancelActive(){var pointer=active;if(pointer!=null)pointer.stop();}
 public JsonNode execute(String code,Map<String,String> args,BooleanSupplier permit){
  if(!SurfacePointerProtocol.TOOLS.contains(code)||!dev.jarvis.shared.protocol.ToolCatalog.valid(code,args))throw new IllegalArgumentException("Invalid surface request");
  String id=args.get("surface_id");var s=surfaces.get(id);
  if(SurfacePointerProtocol.SNAPSHOT.equals(code))return snapshot(id,s,permit);
  var out=JSON.createObjectNode().put("surfaceId",id).put("snapshotId",args.get("snapshot_id")).put("action",args.get("action")).put("ref",args.get("ref")).put("target_ref",args.get("target_ref")).put("released",false);
  String grant=args.getOrDefault("permit_id","");
  if(!"DRIVE".equals(args.get("execution_mode"))||!grant.matches("inp_[0-9a-f]{32}"))return out.put("status","PERMIT_REQUIRED");
  if(usedPermits.size()>=10000||!usedPermits.add(grant))return out.put("status","PERMIT_REPLAYED");
  if(s==null||!safe(s,permit)||s.snapshot==null||!s.snapshot.id.equals(args.get("snapshot_id")))return out.put("status","STALE_SURFACE");
  Snapshot snap=s.snapshot;s.snapshot=null; // A gesture consumes the entire observation, including failed dispatch.
  Page page=s.page();var viewport=page.viewportSize();
  if(viewport==null||snap.epoch!=s.epoch.get()||snap.document!=s.document.get()||!snap.url.equals(page.url())||snap.width!=viewport.width||snap.height!=viewport.height||System.nanoTime()-snap.at>java.time.Duration.ofSeconds(150).toNanos())return out.put("status","STALE_SURFACE");
  Ref from=snap.refs.get(args.get("ref")),to=snap.refs.get(args.get("target_ref"));
  if(from==null||to==null||!fresh(from)||!fresh(to)||("click".equals(args.get("action"))&&from!=to))return out.put("status","STALE_SURFACE");
  var a=new IsolatedSurfacePointer.Point(from.x+from.width/2,from.y+from.height/2);
  var b=new IsolatedSurfacePointer.Point(to.x+to.width/2,to.y+to.height/2);
  var path=new ArrayList<IsolatedSurfacePointer.Point>();path.add(a);
  for(int i=1;i<=12;i++)path.add(new IsolatedSurfacePointer.Point(a.x()+(b.x()-a.x())*i/12,a.y()+(b.y()-a.y())*i/12));
  var pointer=new IsolatedSurfacePointer(page,s.epoch::get,()->safe(s,permit)).project(c->render(page,c));
  active=pointer;
  try{var observed=pointer.observe();var receipt="click".equals(args.get("action"))?pointer.click(observed,a):pointer.drag(observed,path);
   return out.put("status",receipt.status().name()).put("released",receipt.released());
  }catch(RuntimeException failure){return out.put("status","INPUT_UNKNOWN");}
  finally{pointer.close();active=null;s.epoch.incrementAndGet();dispose(snap);}
 }
 private JsonNode snapshot(String id,Surface s,BooleanSupplier permit){
  var out=JSON.createObjectNode().put("surfaceId",id);
  if(s==null)return out.put("status","UNAVAILABLE").put("reason","SURFACE_NOT_REGISTERED");
  if(!safe(s,permit))return out.put("status","PRIVATE").put("reason","SURFACE_AUTHORIZATION_OR_PRIVACY");
  dispose(s.snapshot);s.snapshot=null;
  Page page=s.page();var v=page.viewportSize();if(v==null)return out.put("status","UNAVAILABLE").put("reason","VIEWPORT_REQUIRED");
  var refs=new LinkedHashMap<String,Ref>();var list=out.putArray("refs");
  for(var e:page.querySelectorAll("button,a[href],input,textarea,select,[role],[draggable=true]")){
   if(refs.size()>=16)break;if(!e.isVisible())continue;
   var b=e.boundingBox();if(b==null||b.width<=0||b.height<=0||b.x<0||b.y<0||b.x+b.width>v.width||b.y+b.height>v.height)continue;
   String name=(String)e.evaluate("e=>(e.getAttribute('aria-label')||e.innerText||e.getAttribute('placeholder')||'').slice(0,80)");
   String kind=(String)e.evaluate("e=>e.getAttribute('role')||e.tagName.toLowerCase()");
   if(name.isBlank())continue;if(dev.jarvis.shared.protocol.ToolCatalog.sensitive(name))return JSON.createObjectNode().put("surfaceId",id).put("status","PRIVATE").put("reason","SENSITIVE_CONTENT");String ref="p"+(refs.size()+1);refs.put(ref,new Ref(e,name,kind,b.x,b.y,b.width,b.height));list.addObject().put("ref",ref).put("name",name).put("kind",kind);
  }
  String text=(String)page.evaluate("()=>(document.body?.innerText||'').slice(0,600)");
  if(dev.jarvis.shared.protocol.ToolCatalog.sensitive(text)){s.snapshot=null;return JSON.createObjectNode().put("surfaceId",id).put("status","PRIVATE").put("reason","SENSITIVE_CONTENT");}
  String sid="snp_"+UUID.randomUUID().toString().replace("-","").substring(0,16);
  s.snapshot=new Snapshot(sid,s.epoch.get(),s.document.get(),page.url(),v.width,v.height,System.nanoTime(),refs);
  return out.put("status","OK").put("snapshotId",sid).put("epoch",s.epoch.get()).put("text",text);
 }
 private static boolean safe(Surface s,BooleanSupplier permit){
  if(!permit.getAsBoolean()||!s.authorized.getAsBoolean()||Thread.currentThread().isInterrupted())return false;
  Page p=s.page();return !p.isClosed()&&p.locator("iframe:visible").count()==0&&p.locator("input[type=password]:visible,input[autocomplete=one-time-code]:visible").count()==0;
 }
 private static void dispose(Snapshot snapshot){if(snapshot!=null)for(var ref:snapshot.refs.values())try{ref.element.dispose();}catch(RuntimeException ignored){}}
 private static boolean fresh(Ref ref){
  try{String name=(String)ref.element.evaluate("e=>(e.getAttribute('aria-label')||e.innerText||e.getAttribute('placeholder')||'').slice(0,80)");var b=ref.element.boundingBox();return ref.name.equals(name)&&b!=null&&Math.abs(b.x-ref.x)<0.5&&Math.abs(b.y-ref.y)<0.5&&Math.abs(b.width-ref.width)<0.5&&Math.abs(b.height-ref.height)<0.5&&Boolean.TRUE.equals(ref.element.evaluate("e=>{const b=e.getBoundingClientRect(),t=document.elementFromPoint(b.x+b.width/2,b.y+b.height/2);return e.isConnected&&(t===e||e.contains(t))}"));}catch(RuntimeException stale){return false;}
 }
 private static void render(Page page,IsolatedSurfacePointer.Cursor c){
  page.evaluate("""
   p=>{let h=document.getElementById('__nexa_surface_pointer');if(!h){h=document.createElement('div');h.id='__nexa_surface_pointer';h.style.cssText='position:fixed;z-index:2147483647;pointer-events:none;width:14px;height:14px;border:2px solid white;border-radius:50%;box-shadow:0 0 0 2px #18bda2;transform:translate(-50%,-50%)';document.documentElement.append(h)}h.style.left=p.x+'px';h.style.top=p.y+'px';h.style.display='block';h.style.background=p.held?'#18bda2':'transparent';h.dataset.state=p.state;h.dataset.held=String(p.held);clearTimeout(h._hide);if(!p.held)h._hide=setTimeout(()=>h.style.display='none',1800)}
   """,Map.of("x",c.x(),"y",c.y(),"held",c.held(),"state",c.state()));
 }
 @Override public void close(){cancelActive();for(var s:surfaces.values()){dispose(s.snapshot);s.cleanup.run();}surfaces.clear();}
}
