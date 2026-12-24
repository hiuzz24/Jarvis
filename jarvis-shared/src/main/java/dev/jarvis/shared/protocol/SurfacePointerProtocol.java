package dev.jarvis.shared.protocol;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;
/** Managed surface input is separate from the shared Windows pointer. */
public final class SurfacePointerProtocol {
 public static final String SNAPSHOT="surface_snapshot", POINTER="surface_pointer";
 public static final Set<String> TOOLS=Set.of(SNAPSHOT,POINTER);
 public static boolean validOutput(String code,JsonNode n){
  if(n==null||!n.isObject()||n.toString().length()>3500||!n.path("surfaceId").asText().matches("srf_[0-9a-f]{16}"))return false;
  if(SNAPSHOT.equals(code)){
   if(!Set.of("OK","UNAVAILABLE","PRIVATE").contains(n.path("status").asText()))return false;
   if(!"OK".equals(n.path("status").asText()))return n.size()==3&&n.path("reason").isTextual();
   if(n.size()!=6||!n.path("snapshotId").asText().matches("snp_[0-9a-f]{16}")||!n.path("text").isTextual()||n.path("text").asText().length()>600||!n.path("epoch").isIntegralNumber()||!n.path("refs").isArray()||n.path("refs").size()>16)return false;
   for(var ref:n.path("refs"))if(ref.size()!=3||!ref.path("ref").asText().matches("p[1-9][0-9]?")||!ref.path("name").isTextual()||ref.path("name").asText().length()>80||!ref.path("kind").isTextual())return false;
   return true;
  }
  return POINTER.equals(code)&&n.size()==7&&n.path("snapshotId").asText().matches("snp_[0-9a-f]{16}")&&Set.of("click","drag").contains(n.path("action").asText())&&Set.of("DISPATCHED_UNVERIFIED","CANCELLED","STALE_SURFACE","INVALID_PATH","INPUT_UNKNOWN","PERMIT_REQUIRED","PERMIT_REPLAYED").contains(n.path("status").asText())&&n.path("ref").asText().matches("p[1-9][0-9]?")&&n.path("target_ref").asText().matches("p[1-9][0-9]?")&&n.path("released").isBoolean();
 }
 private SurfacePointerProtocol(){}
}
