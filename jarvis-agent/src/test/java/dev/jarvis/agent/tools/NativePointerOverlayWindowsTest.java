package dev.jarvis.agent.tools;
import com.sun.jna.*;import com.sun.jna.win32.*;import com.sun.jna.platform.win32.*;import com.sun.jna.platform.win32.WinDef.*;
import org.junit.jupiter.api.Test;import org.junit.jupiter.api.condition.*;
import java.nio.file.*;import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
@EnabledOnOs(OS.WINDOWS) @EnabledIfEnvironmentVariable(named="NEXA_NATIVE_OVERLAY_TEST",matches="1")
class NativePointerOverlayWindowsTest {
 interface Hit extends StdCallLibrary {Hit API=Native.load("user32",Hit.class,W32APIOptions.DEFAULT_OPTIONS);HWND WindowFromPoint(POINT.ByValue point);boolean IsWindowEnabled(HWND hwnd);}
 static void waitFor(java.util.function.BooleanSupplier condition)throws Exception{long end=System.nanoTime()+5_000_000_000L;while(System.nanoTime()<end){if(condition.getAsBoolean())return;Thread.sleep(10);}fail("Native display feedback did not reach expected state");}
 @Test void displayDoesNotActivateOrInterceptAndOldPermitCannotRedisplay()throws Exception{
  long handle;
  try(var overlay=new NativePointerOverlay()){
   var permit=new AtomicBoolean(true);var old=overlay.begin(permit::get);old.accept(new NativePointerOverlay.Event(100,100,true));
   try{waitFor(()->{old.accept(new NativePointerOverlay.Event(100,100,true));return overlay.hwnd()!=0&&User32.INSTANCE.IsWindowVisible(new HWND(Pointer.createConstant(overlay.hwnd())))&&overlay.diagnostics().get("painted")>0;});}catch(AssertionError failure){String evidence=System.getenv("NEXA_NATIVE_OVERLAY_EVIDENCE_DIR");if(evidence!=null)Files.writeString(Path.of(evidence,"native-pointer-diagnostic.json"),new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(overlay.diagnostics()));throw new AssertionError("Native display state: "+overlay.diagnostics(),failure);}handle=overlay.hwnd();HWND h=new HWND(Pointer.createConstant(handle));
   assertTrue(User32.INSTANCE.IsWindowVisible(h));assertFalse(Hit.API.IsWindowEnabled(h));int style=User32.INSTANCE.GetWindowLong(h,-20);assertEquals(0x080800A0,style&0x080800A0);
   var point=new POINT.ByValue();point.x=100;point.y=100;HWND hit=Hit.API.WindowFromPoint(point);assertTrue(hit==null||Pointer.nativeValue(hit.getPointer())!=handle,"Overlay must not be the input target");var foreground=User32.INSTANCE.GetForegroundWindow();assertTrue(foreground==null||Pointer.nativeValue(foreground.getPointer())!=handle);
   assertTrue(overlay.hideAndAwait());old.accept(new NativePointerOverlay.Event(200,200,false));Thread.sleep(60);assertFalse(User32.INSTANCE.IsWindowVisible(h));
   var next=overlay.begin(permit::get);next.accept(new NativePointerOverlay.Event(120,120,false));waitFor(()->User32.INSTANCE.IsWindowVisible(h));permit.set(false);waitFor(()->!User32.INSTANCE.IsWindowVisible(h));assertEquals(0L,overlay.diagnostics().get("failures"));
   String evidence=System.getenv("NEXA_NATIVE_OVERLAY_EVIDENCE_DIR");if(evidence!=null)Files.writeString(Path.of(evidence,"native-pointer-display.json"),"{\"painted\":"+overlay.diagnostics().get("painted")+",\"clickThrough\":true,\"nonActivating\":true,\"oldScopeSuppressed\":true,\"revocationHides\":true}");
  }
  assertFalse(User32.INSTANCE.IsWindow(new HWND(Pointer.createConstant(handle))));
 }

 @Test void markerCanMoveBetweenTwoReportedPositionsWithoutTakingFocus() throws Exception {
  try (var overlay = new NativePointerOverlay()) {
   var feed = overlay.begin(() -> true);
   feed.accept(new NativePointerOverlay.Event(220,180,false));
   waitFor(() -> overlay.hwnd()!=0 && overlay.diagnostics().get("painted")>0);
   var handle = new HWND(Pointer.createConstant(overlay.hwnd()));
   var box = new RECT();
   assertTrue(User32.INSTANCE.GetWindowRect(handle,box));
   int first = box.left;
   assertTrue(first <= 220 && box.right > 220);
   feed.accept(new NativePointerOverlay.Event(590,320,false));
   waitFor(() -> User32.INSTANCE.GetWindowRect(handle,box) && box.left > first
           && box.left <= 590 && box.right > 590 && box.top <= 320 && box.bottom > 320);
   var point = new POINT.ByValue();
   point.x = 590;
   point.y = 320;
   assertNotEquals(handle, Hit.API.WindowFromPoint(point));
   assertNotEquals(handle, User32.INSTANCE.GetForegroundWindow());
   assertTrue(overlay.hideAndAwait());
   assertEquals(2,overlay.diagnostics().get("published"));
   assertEquals(0,overlay.diagnostics().get("failures"));
  }
 }

 @Test void oneClickHasAnObservableLifetimeWithoutRepublishing() throws Exception {
  try (var overlay = new NativePointerOverlay()) {
   var events = overlay.begin(() -> true);
   // As with a very fast background click, the input side never waits on drawing.
   events.accept(new NativePointerOverlay.Event(116, 130, true));
   events.accept(new NativePointerOverlay.Event(116, 130, false));
   waitFor(() -> overlay.hwnd() != 0 && overlay.diagnostics().get("painted") > 0
           && User32.INSTANCE.IsWindowVisible(new HWND(Pointer.createConstant(overlay.hwnd()))));
   var h = new HWND(Pointer.createConstant(overlay.hwnd()));
   var point = new POINT.ByValue();
   point.x = 116;
   point.y = 130;
   var target = Hit.API.WindowFromPoint(point);
   assertNotEquals(h, target);
   assertNotEquals(h, User32.INSTANCE.GetForegroundWindow());
   assertFalse(Hit.API.IsWindowEnabled(h));
   long firstVisible = System.nanoTime();
   waitFor(() -> !User32.INSTANCE.IsWindowVisible(h));
   long observedMs = (System.nanoTime() - firstVisible) / 1_000_000L;
   assertEquals(2L, overlay.diagnostics().get("published"));
   assertEquals(0L, overlay.diagnostics().get("failures"));
   assertTrue(observedMs > 0);
   System.out.println("NEXA one click observedToHiddenMs=" + observedMs);
  }
 }

 @Test void runMarkerRemainsAboveAnOverlappingTopmostWindowAfterCapture() throws Exception {
  var api = User32.INSTANCE;
  // An opaque test surface in our own process. Never promote, inspect or move another app.
  var dpi = NativePointerOverlay.DisplayApi.INSTANCE.SetThreadDpiAwarenessContext(Pointer.createConstant(-4L));
  assertNotNull(dpi);
  HWND backing = null;
  try (var overlay = new NativePointerOverlay()) {
   backing = api.CreateWindowEx(0x080800A8, "STATIC", "", 0x88000006,
           55, 70, 240, 175, null, null, null, null);
   assertNotNull(backing);
   assertTrue(api.SetLayeredWindowAttributes(backing, 0, (byte)255, 2));
   assertTrue(api.SetWindowPos(backing, null, 0, 0, 0, 0, 0x0057));
   assertEquals(8, api.GetWindowLong(backing, -20) & 8);
   var permit = new AtomicBoolean(true);
   var publish = overlay.beginRun(java.util.UUID.randomUUID(), permit::get);
   publish.accept(new NativePointerOverlay.Event(160, 155, false));
   waitFor(() -> overlay.hwnd() != 0 && overlay.diagnostics().get("painted") > 0);
   HWND marker = new HWND(Pointer.createConstant(overlay.hwnd()));
   assertAbove(marker, backing);
   assertTrue(overlay.hideForCaptureAndAwait());
   assertFalse(api.IsWindowVisible(marker));
   overlay.resumeAfterCapture();
   waitFor(() -> api.IsWindowVisible(marker));
   assertAbove(marker, backing);
   permit.set(false);
   waitFor(() -> !api.IsWindowVisible(marker));
   assertEquals(0, overlay.diagnostics().get("failures"));
  } finally {
   if (backing != null) api.DestroyWindow(backing);
   NativePointerOverlay.DisplayApi.INSTANCE.SetThreadDpiAwarenessContext(dpi);
  }
 }

 private static void assertAbove(HWND marker, HWND backing) {
  var api = User32.INSTANCE;
  int[] positions = {0, 0, 0};
  api.EnumWindows((h, unused) -> {
   if (h.equals(marker)) positions[0] = ++positions[2];
   if (h.equals(backing)) positions[1] = ++positions[2];
   return positions[2] < 2;
  }, null);
  assertTrue(api.IsWindowVisible(marker));
  assertEquals(0x080800A8, api.GetWindowLong(marker, -20) & 0x080800A8);
  assertEquals(1, positions[0], "Marker must precede the opaque test surface in Z order");
  assertEquals(2, positions[1]);
  var box = new RECT();
  var cover = new RECT();
  assertTrue(api.GetWindowRect(marker, box) && api.GetWindowRect(backing, cover));
  assertTrue(box.left < cover.right && box.right > cover.left
          && box.top < cover.bottom && box.bottom > cover.top, "Windows must overlap");
  assertNotEquals(marker, api.GetForegroundWindow());
  assertFalse(Hit.API.IsWindowEnabled(marker));
  var point = new POINT.ByValue();
  point.x = 160;
  point.y = 155;
  assertNotEquals(marker, Hit.API.WindowFromPoint(point));
 }
}
