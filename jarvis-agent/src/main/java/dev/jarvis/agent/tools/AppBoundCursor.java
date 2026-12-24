package dev.jarvis.agent.tools;
import com.microsoft.playwright.Locator;import java.util.Map;import java.nio.charset.StandardCharsets;
/** Fixed, non-activating renderer scene. The caller must have verified the owned application and exact control. */
final class AppBoundCursor {
 record Receipt(boolean visible,String state,String surface,String reason){}
 private static final String SCRIPT=load();
 private static String load(){try(var in=AppBoundCursor.class.getResourceAsStream("/virtual-cursor.js")){if(in==null)throw new IllegalStateException("Cursor resource missing");return new String(in.readAllBytes(),StandardCharsets.UTF_8);}catch(java.io.IOException e){throw new IllegalStateException(e);}}
 static Receipt show(Locator element,String url,String query,String name,String kind,String action,String state){
  String label=switch(state){case "VERIFIED"->"Đã xác minh";case "BLOCKED"->"Đã dừng";default->switch(action){case "click"->"Bấm tab";case "type"->"Gõ văn bản";case "ctrl+f"->"Ctrl+F";case "escape"->"Đóng tìm kiếm";case "hotkey"->"Chọn toàn bộ";default->"Chỉ dẫn";};};
  return show(element,url,query,name,kind,action,state,label,"emerald","box",state.equals("VERIFIED")?3500:6000);
 }
 static Receipt show(Locator element,String url,String query,String name,String kind,String action,String state,String label,String color,String style,int ttlMs){
  Object value=element.evaluate(SCRIPT,Map.of("url",url,"query",query,"name",name,"kind",kind,"action",action,"state",state,"label",label,"ttlMs",Math.max(1500,Math.min(30000,ttlMs)),"color",color,"style",style));
  if(!(value instanceof Map<?,?> m))return new Receipt(false,state,"APP_BOUND","NO_READBACK");
  return new Receipt(Boolean.TRUE.equals(m.get("visible")),state,"APP_BOUND",String.valueOf(m.getOrDefault("reason",null)));
 }
}