package dev.jarvis.agent.tools;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.AriaRole;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolvedControl;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.net.*;import java.nio.charset.StandardCharsets;import java.nio.file.*;import java.util.*;import java.util.function.BooleanSupplier;

/** App-bound virtual input. Only fresh signed Code drafts registered by our launcher are attachable. */
final class ManagedCodeDrafts implements AutoCloseable {
    private final Map<Integer,Draft> drafts=new java.util.concurrent.ConcurrentHashMap<>();
    private Playwright playwright;
    private String lastFindReason;
    record ActionObservation(boolean verified, String reason) {}
    synchronized ActionObservation executeObserved(ResolvedControl control,String action,String text,BooleanSupplier permit)throws Exception {
        lastFindReason=null;
        boolean verified=execute(control,action,text,permit);
        return new ActionObservation(verified,verified?lastFindReason:null);
    }
    static String searchVerification(String requested,String actual,int currentMatches,String countLabel,boolean literalMode,boolean literalPresent) {
        if(!literalMode || !Objects.equals(requested,actual))return null;
        if(currentMatches==1 && literalPresent)return "LITERAL_MATCH";
        if(currentMatches==0 && !literalPresent && "No results".equalsIgnoreCase(countLabel.strip()))return "NO_LITERAL_MATCH";
        return null;
    }
    private java.util.UUID activeTask;
    private final java.util.concurrent.ScheduledExecutorService cursorEvents=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{var t=new Thread(r,"nexa-cursor-events");t.setDaemon(true);return t;});
    ManagedCodeDrafts(){cursorEvents.scheduleWithFixedDelay(this::pumpCursorEvents,150,150,java.util.concurrent.TimeUnit.MILLISECONDS);}
    private synchronized void pumpCursorEvents(){
        // Playwright dispatches console/close callbacks only while its synchronous loop is pumped.
        // Serialize with all adapter operations; never block the physical input hook.
        for(var d:drafts.values())try{if(!d.page().isClosed())d.page().waitForTimeout(1);}catch(RuntimeException disconnected){}
    }
    synchronized void prepareTask(java.util.UUID task){
        if(task.equals(activeTask))return;
        activeTask=task;
        if(stoppedDrafts.isEmpty())return;
        for(var d:drafts.values())try{if(!d.page().isClosed()&&trustedPage(d.page().url()))d.page().evaluate("()=>{const s=window.__nexaCursorV1;if(s){s.stopped=false;s.host.style.display='none';s.host.dataset.state='READY';clearInterval(s.guard);clearTimeout(s.timer);}}");}catch(RuntimeException ignored){}
        stoppedDrafts.clear();cursorOwners.clear();cursorReceipts.clear();
    }
    private final Map<Integer,AppBoundCursor.Receipt> cursorReceipts=new HashMap<>();
    private final Set<Integer> stoppedDrafts=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private java.util.function.LongSupplier ownerEpoch=()->0L;
    private Runnable stopListener=()->{};
    private final java.util.concurrent.ExecutorService cursorCleanup=new java.util.concurrent.ThreadPoolExecutor(1,1,0,java.util.concurrent.TimeUnit.MILLISECONDS,new java.util.concurrent.ArrayBlockingQueue<>(16),r->{var t=new Thread(r,"nexa-cursor-cleanup");t.setDaemon(true);return t;},new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    void clearCursorsAsync(){var owners=Map.copyOf(cursorOwners);if(owners.isEmpty())return;cursorCleanup.execute(()->{synchronized(this){for(var d:drafts.values())if(owners.containsKey(d.pid())&&Objects.equals(owners.get(d.pid()),cursorOwners.get(d.pid())))hideCursor(d);}});}
    private final ThreadLocal<java.util.UUID> cursorRequest=new ThreadLocal<>();
    private final Map<Integer,java.util.UUID> cursorOwners=new java.util.concurrent.ConcurrentHashMap<>();
    void beginCursorRequest(java.util.UUID id){cursorRequest.set(id);}
    void endCursorRequest(){cursorRequest.remove();}
    void cancelCursorRequest(java.util.UUID id){if(id==null||!cursorOwners.containsValue(id))return;cursorCleanup.execute(()->{synchronized(this){for(var d:drafts.values())if(id.equals(cursorOwners.get(d.pid())))hideCursor(d);}});}
    private void hideCursor(Draft d){try{if(!d.page().isClosed()&&trustedPage(d.page().url()))d.page().evaluate("()=>{const s=window.__nexaCursorV1;if(s){s.host.style.display='none';s.host.dataset.state='CANCELLED';clearInterval(s.guard);clearTimeout(s.timer);}}");cursorReceipts.put(d.pid(),new AppBoundCursor.Receipt(false,"BLOCKED","APP_BOUND","CANCELLED"));}catch(RuntimeException ignored){}}
    synchronized void configureCursor(java.util.function.LongSupplier epoch,Runnable stop){ownerEpoch=epoch;stopListener=stop;}
    synchronized AppBoundCursor.Receipt cursorReceipt(ResolvedControl c){return cursorReceipts.get(c.window().pid());}
    static boolean ownerIntervened(long before,long now,long foreground,long target){return before!=now&&foreground==target;}
    private static long foreground(){var h=com.sun.jna.platform.win32.User32.INSTANCE.GetForegroundWindow();return h==null?0:com.sun.jna.Pointer.nativeValue(h.getPointer());}
    private void cursor(Draft d,Locator element,ResolvedControl c,String action,String state){var receipt=AppBoundCursor.show(element,d.page().url(),d.query(),c.name(),c.kind(),action,state);cursorReceipts.put(d.pid(),receipt);System.out.println("NEXA cursor backend=APP_BOUND action="+action+" state="+state+" visible="+receipt.visible()+" reason="+receipt.reason());}
    synchronized void clearCursors(){for(var d:drafts.values())hideCursor(d);}

    private record Draft(int pid,long started,Path executable,Path folder,String query,int port,Browser browser,Page page) {}
    static int freePort() throws Exception {try(var socket=new java.net.ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){return socket.getLocalPort();}}
    synchronized void register(int pid,Path exe,Path folder,String query,int port,BooleanSupplier permit)throws Exception {
        WindowsTools.check(permit);
        if(!query.matches("NEXA_DRAFT_[a-f0-9]{12}")||!folder.toRealPath().getFileName().toString().equals(query.substring(11)))throw new ToolFailure(Error.ACCESS_DENIED);
        var process=ProcessHandle.of(pid).orElseThrow();long started=process.info().startInstant().orElseThrow().toEpochMilli();
        if(!Files.isSameFile(exe,Path.of(process.info().command().orElseThrow())))throw new ToolFailure(Error.ACCESS_DENIED);
        System.out.println("NEXA draft startup phase=PORT_VERIFY_BEGIN backend=WIN32_TCP");
        if(!Win32TcpOwnership.owned(port,pid))throw new ToolFailure(Error.ACCESS_DENIED);
        WindowsTools.check(permit);System.out.println("NEXA draft startup phase=PORT_VERIFIED backend=WIN32_TCP");
        if(playwright==null)playwright=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
        Browser browser=playwright.chromium().connectOverCDP("http://127.0.0.1:"+port,new BrowserType.ConnectOverCDPOptions().setTimeout(7000));
        Page selected=null;for(var context:browser.contexts())for(var page:context.pages())if(trustedPage(page.url())&&page.title().startsWith(query+" - ")){if(selected!=null){browser.close();throw new ToolFailure(Error.ACCESS_DENIED);}selected=page;}
        if(selected==null){browser.close();throw new ToolFailure(Error.WINDOW_NOT_FOUND);}
        final int ownedPid=pid;selected.onConsoleMessage(message->{if("NEXA_CURSOR_OWNER_STOP".equals(message.text())){stoppedDrafts.add(ownedPid);stopListener.run();}});
        WindowsTools.check(permit);if(!Win32TcpOwnership.owned(port,pid))throw new ToolFailure(Error.ACCESS_DENIED);
        // Lifecycle metadata only: no page titles, document text or private paths.
        selected.onClose(page->System.out.println("NEXA draft lifecycle event=PAGE_CLOSED pid="+ownedPid));
        browser.onDisconnected(value->System.out.println("NEXA draft lifecycle event=CDP_DISCONNECTED pid="+ownedPid));
        process.onExit().thenAccept(value->System.out.println("NEXA draft lifecycle event=PROCESS_EXIT pid="+ownedPid));
        drafts.put(pid,new Draft(pid,started,exe.toRealPath(),folder.toRealPath(),query,port,browser,selected));
    }
    static boolean trustedPage(String url){return url!=null&&url.startsWith("vscode-file://vscode-app/")&&url.split("\\?",2)[0].endsWith("/workbench.html");}
    boolean owns(ResolvedControl control) {return ownsWindow(control.window());}
    boolean ownsWindow(WindowsUiaInspector.WindowCandidate window) {
        Draft draft=drafts.get(window.pid());if(draft==null)return false;
        try{var p=ProcessHandle.of(draft.pid()).orElseThrow();return p.isAlive()&&p.info().startInstant().orElseThrow().toEpochMilli()==draft.started()
            &&Files.isSameFile(draft.executable(),Path.of(p.info().command().orElseThrow()))&&window.title().startsWith(draft.query()+" - ");}catch(Exception unavailable){return false;}
    }
    boolean observes(WindowsUiaInspector.WindowCandidate window,WindowsUiaInspector.RawRef ref){
        if(!ownsWindow(window))return true;
        return observableDraftControl(drafts.get(window.pid()).query(),ref.kind(),ref.name());
    }
    static boolean observableDraftControl(String query,String kind,String name){return query.matches("NEXA_DRAFT_[a-f0-9]{12}")&&Set.of("edit","tab").contains(kind)&&(Set.of(query+"_A.txt",query+"_B.txt").contains(name)||("edit".equals(kind)&&"Find".equals(name)));}
    boolean supports(ResolvedControl control,String action,String text){var d=drafts.get(control.window().pid());return d!=null&&owns(control)&&permittedControl(d.query(),control.kind(),control.name(),action,text);}
    static boolean permittedControl(String query,String kind,String name,String action,String text) {
        if(!observableDraftControl(query,kind,name))return false;
        if("type".equals(action))return "edit".equals(kind)&&text!=null&&!text.isBlank()&&text.length()<=200
                &&!dev.jarvis.shared.protocol.ToolCatalog.containsTypeCredential(text)
                &&text.codePoints().noneMatch(c->Character.isISOControl(c)||c==0x2028||c==0x2029);
        if("Find".equals(name))return "hotkey".equals(action)&&"escape".equalsIgnoreCase(text);
        return switch(action){
            case "click" -> "tab".equals(kind);
            case "hotkey" -> "edit".equals(kind)&&("ctrl+a".equalsIgnoreCase(text)||"ctrl+f".equalsIgnoreCase(text));
            default -> false;
        };
    }

    // Bind to the active document's actual search input. Labels alone never authorize an edit.
    private static Locator focusedSearch(Page page) {
        return page.locator(".monaco-editor .find-widget textarea[aria-label='Find']:focus:visible");
    }
    private static boolean ownedSearch(Locator input,String query) {
        return input.count()==1 && Boolean.TRUE.equals(input.evaluate("""
            (e,q) => {
              const root=e.closest('.monaco-editor');
              const active=document.querySelectorAll('.tabs-container [role=tab][aria-selected=true]');
              return !!root && active.length===1 && [q+'_A.txt',q+'_B.txt'].some(n=>active[0].textContent.trim()===n||active[0].getAttribute('aria-label')===n)
                  && e===document.activeElement && !e.disabled && !e.readOnly;
            }
            """,query));
    }
    private static String searchObservation(Locator input,String text){
        Object raw=input.evaluate("""
            (e,t) => {
              const root=e.closest('.monaco-editor');
              if(!root)return null;
              const count=root.querySelector('.find-widget .matchesCount');
              const literalPresent=Array.from(root.querySelectorAll('.view-lines .view-line')).some(l=>
                l.textContent.replaceAll(String.fromCharCode(160),' ').toLowerCase().includes(t.toLowerCase()));
              return {actual:e.value,current:root.querySelectorAll('.currentFindMatch').length,
                label:count?.textContent?.trim()??'',literalMode:root.querySelectorAll('.find-widget .checked').length===0,literalPresent};
            }
            """,text);
        if(!(raw instanceof Map<?,?> v) || !(v.get("current") instanceof Number n))return null;
        return searchVerification(text,String.valueOf(v.get("actual")),n.intValue(),String.valueOf(v.get("label")),Boolean.TRUE.equals(v.get("literalMode")),Boolean.TRUE.equals(v.get("literalPresent")));
    }
    /** Never calls BringToFront, SetFocus, SendInput or OS keyboard/mouse APIs. */
    synchronized boolean execute(ResolvedControl control,String action,String text,BooleanSupplier permit)throws Exception {
        if(!owns(control))throw new ToolFailure(Error.WINDOW_NOT_FOUND);Draft d=drafts.get(control.window().pid());
        if(!permittedControl(d.query(),control.kind(),control.name(),action,text))return false;
        long epoch=ownerEpoch.getAsLong();BooleanSupplier original=permit;
        BooleanSupplier guarded=()->original.getAsBoolean()&&!stoppedDrafts.contains(d.pid())&&!ownerIntervened(epoch,ownerEpoch.getAsLong(),foreground(),control.window().hwnd());
        permit=guarded;WindowsTools.check(permit);if(cursorRequest.get()!=null)cursorOwners.put(d.pid(),cursorRequest.get());Page page=d.page();if(page.isClosed()||!trustedPage(page.url())||!page.title().startsWith(d.query()+" - "))throw new ToolFailure(Error.ACCESS_DENIED);
        var tab=page.getByRole(AriaRole.TAB,new Page.GetByRoleOptions().setName(control.name()).setExact(true));
        if(action.equals("click")){
            if(tab.count()!=1)return false;
            dismissWelcome(page,permit);
            try{tab.click(new Locator.ClickOptions().setTrial(true).setTimeout(2000));}
            catch(TimeoutError blocked){
                // A trial never sends the click. Re-locate only this owned tab after layout changes.
                WindowsTools.check(permit);
                if(page.isClosed() || !trustedPage(page.url()) || !page.title().startsWith(d.query()+" - ")
                        || tab.count()!=1)throw blocked;
                dismissWelcome(page,permit);
                tab.scrollIntoViewIfNeeded(new Locator.ScrollIntoViewIfNeededOptions().setTimeout(1200));
                WindowsTools.check(permit);
                tab.click(new Locator.ClickOptions().setTrial(true).setTimeout(2000));
            }
            cursor(d,tab,control,action,"POINTING");if(!cursorReceipts.get(d.pid()).visible())return false;
            page.waitForTimeout(180);WindowsTools.check(permit);cursor(d,tab,control,action,"ACTING");WindowsTools.check(permit);
            if(!cursorReceipts.get(d.pid()).visible() || !owns(control) || tab.count()!=1)return false;
            tab.evaluate("e=>{for(const type of ['mousedown','mouseup','click'])e.dispatchEvent(new MouseEvent(type,{bubbles:true,cancelable:true,button:0,buttons:type==='mousedown'?1:0}));}");
            boolean verified="true".equals(tab.getAttribute("aria-selected"));cursor(d,tab,control,action,verified?"VERIFIED":"BLOCKED");return verified;
        }
        if("Find".equals(control.name())){
            Locator input=focusedSearch(page);
            if(!ownedSearch(input,d.query()))return false;
            String searchGesture="hotkey".equals(action)&&"escape".equalsIgnoreCase(text)?"escape":action;
            cursor(d,input,control,searchGesture,"POINTING");
            page.waitForTimeout(180);WindowsTools.check(permit);
            cursor(d,input,control,searchGesture,"ACTING");
            if(!cursorReceipts.get(d.pid()).visible()||!owns(control)||!ownedSearch(input,d.query()))return false;
            WindowsTools.check(permit);
            if("hotkey".equals(action)&&"escape".equalsIgnoreCase(text)) {
                page.keyboard().press("Escape");
                for(int i=0;i<12;i++) {
                    page.waitForTimeout(90);WindowsTools.check(permit);if(!owns(control))return false;
                    boolean focused=false;
                    for(String name:List.of(d.query()+"_A.txt",d.query()+"_B.txt")) {
                        var editor=page.getByRole(AriaRole.TEXTBOX,new Page.GetByRoleOptions().setName(name).setExact(true));
                        if(editor.count()==1 && Boolean.TRUE.equals(editor.evaluate("e=>e.isConnected&&(document.activeElement===e||e.contains(document.activeElement))")))focused=true;
                    }
                    if(page.locator(".find-widget textarea:visible").count()==0 && focused){lastFindReason="FIND_CLOSED";return true;}
                }
                return false;
            }
            input.fill(text,new Locator.FillOptions().setTimeout(1200));
            boolean found=false;
            for(int i=0;i<12;i++){
                page.waitForTimeout(90);WindowsTools.check(permit);
                if(!owns(control)||!ownedSearch(input,d.query()))return false;
                String observed=searchObservation(input,text);if(observed!=null){lastFindReason=observed;found=true;break;}
            }
            cursor(d,input,control,action,found?"VERIFIED":"BLOCKED");
            return found;
        }
        // Only the exact active file's accessible editor may receive renderer-local input.
        var editor=page.getByRole(AriaRole.TEXTBOX,new Page.GetByRoleOptions().setName(control.name()).setExact(true));
        if(editor.count()!=1)return false;
        boolean find="hotkey".equals(action)&&"ctrl+f".equalsIgnoreCase(text);
        String gesture=find?"ctrl+f":action;
        if(page.locator(".find-widget textarea:visible").count()!=0)return false;
        cursor(d,editor,control,gesture,"POINTING");if(!cursorReceipts.get(d.pid()).visible())return false;
        page.waitForTimeout(180);WindowsTools.check(permit);cursor(d,editor,control,gesture,"ACTING");WindowsTools.check(permit);
        if(!cursorReceipts.get(d.pid()).visible() || !owns(control) || editor.count()!=1)return false;
        editor.focus(new Locator.FocusOptions().setTimeout(2000));WindowsTools.check(permit);
        if(!Boolean.TRUE.equals(editor.evaluate("e=>e.isConnected && (document.activeElement===e || e.contains(document.activeElement))")))return false;
        if(find){
            WindowsTools.check(permit);
            page.keyboard().press("Control+f");
            Locator input=focusedSearch(page);
            for(int i=0;i<12;i++){
                page.waitForTimeout(80);WindowsTools.check(permit);
                if(!owns(control))return false;
                if(ownedSearch(input,d.query())){
                    cursor(d,input,control,gesture,"VERIFIED");return true;
                }
            }
            cursor(d,editor,control,gesture,"BLOCKED");return false;
        }
        String expected=null;
        if(action.equals("type")){
            Object before=editor.evaluate("e=>({value:e.editContext?.text??e.value??e.textContent??'',start:e.editContext?.selectionStart??e.selectionStart??-1,end:e.editContext?.selectionEnd??e.selectionEnd??-1,selected:getSelection()?.toString()??'',actual:e.value??e.textContent??''})");
            if(!(before instanceof Map<?,?> values))return false;
            String existing=String.valueOf(values.get("actual"));if(existing.equals("\n")&&"".equals(values.get("value")))existing="";
            if(!(values.get("start") instanceof Number a)||!(values.get("end") instanceof Number b)||a.intValue()<0||b.intValue()<a.intValue()||b.intValue()>existing.length())return false;
            expected=existing.substring(0,a.intValue())+text+existing.substring(b.intValue());if(expected.length()>200)return false;
            WindowsTools.check(permit);
            page.keyboard().insertText(text);
        }
        else page.keyboard().press("Control+a");
        // Verification uses the renderer's real text input surface, not an injected model receipt.
        Object state=editor.evaluate("e=>({value:e.editContext?.text??e.value??e.textContent??'',start:e.editContext?.selectionStart??e.selectionStart??-1,end:e.editContext?.selectionEnd??e.selectionEnd??-1,selected:getSelection()?.toString()??'',actual:e.value??e.textContent??''})");
        if(!(state instanceof Map<?,?> values))return false;
        String value=String.valueOf(values.get("value")),actual=String.valueOf(values.get("actual"));
        boolean verified=action.equals("type")?actual.equals(expected):selectedEntireDraft(values);
        cursor(d,editor,control,action,verified?"VERIFIED":"BLOCKED");return verified;
    }
    static boolean selectedEntireDraft(Map<?,?> values){
        String value=String.valueOf(values.get("value")),actual=String.valueOf(values.get("actual"));
        if(actual.isBlank()||actual.length()>200)return false;
        if(values.get("start") instanceof Number a&&values.get("end") instanceof Number b&&a.intValue()>=0&&b.intValue()<=value.length()&&b.intValue()>=a.intValue())
            return value.substring(a.intValue(),b.intValue()).equals(actual);
        return actual.equals(String.valueOf(values.get("selected")));
    }
    private static boolean dismissWelcome(Page page,BooleanSupplier permit) {
        var dialog=page.getByRole(AriaRole.DIALOG,new Page.GetByRoleOptions().setName("Welcome to Visual Studio Code").setExact(true));
        if(dialog.count()!=1||!dialog.isVisible())return false;
        WindowsTools.check(permit);
        dialog.getByRole(AriaRole.BUTTON,new Locator.GetByRoleOptions().setName("Close").setExact(true)).click(new Locator.ClickOptions().setTimeout(1500));
        dialog.waitFor(new Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN).setTimeout(2000));return true;
    }
    synchronized AppBoundCursor.Receipt guide(ResolvedControl control,String label,String color,String style,int seconds,BooleanSupplier permit){
        WindowsTools.check(permit);if(!owns(control))throw new ToolFailure(Error.WINDOW_NOT_FOUND);var d=drafts.get(control.window().pid());
        if(stoppedDrafts.contains(d.pid())||!observableDraftControl(d.query(),control.kind(),control.name())||!trustedPage(d.page().url()))throw new ToolFailure(Error.ACCESS_DENIED);
        Locator target=control.kind().equals("tab")?d.page().getByRole(AriaRole.TAB,new Page.GetByRoleOptions().setName(control.name()).setExact(true)):d.page().getByRole(AriaRole.TEXTBOX,new Page.GetByRoleOptions().setName(control.name()).setExact(true));
        if(cursorRequest.get()!=null)cursorOwners.put(d.pid(),cursorRequest.get());
        var receipt=AppBoundCursor.show(target,d.page().url(),d.query(),control.name(),control.kind(),"guide","POINTING",label,color,style,Math.max(2,Math.min(30,seconds))*1000);cursorReceipts.put(d.pid(),receipt);
        System.out.println("NEXA cursor backend=APP_BOUND action=guide state=POINTING visible="+receipt.visible());return receipt;
    }
    Page pageForTest(int pid){return drafts.get(pid).page();}
    @Override public synchronized void close(){cursorEvents.shutdownNow();cursorCleanup.shutdownNow();clearCursors();cursorOwners.clear();cursorReceipts.clear();stoppedDrafts.clear();for(var d:drafts.values())try{d.browser().close();}catch(Exception ignored){}drafts.clear();if(playwright!=null){playwright.close();playwright=null;}}
}
