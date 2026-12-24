package dev.jarvis.agent.tools;
import com.sun.jna.Memory;import com.sun.jna.platform.win32.IPHlpAPI;import com.sun.jna.ptr.IntByReference;
/** Read-only OS ownership proof for the exact IPv4 loopback listener. No shell or connection fallback. */
final class Win32TcpOwnership {
 static int hostPort(int network){return ((network&255)<<8)|((network>>>8)&255);}
 static boolean rowsOwned(IPHlpAPI.MIB_TCPROW_OWNER_PID[] rows,int port,int pid){
  if(port<1||port>65535||pid<1)return false;boolean found=false;
  for(var row:rows){if(hostPort(row.dwLocalPort)!=port||row.dwState!=2)continue;if(row.dwLocalAddr==0)return false;if(row.dwLocalAddr==0x0100007f){if(row.dwOwningPid!=pid)return false;found=true;}}
  return found;
 }
 static boolean owned(int port,int pid){
  if(port<1||port>65535||pid<1)return false;
  for(int attempt=0;attempt<3;attempt++){
   var size=new IntByReference();int first=IPHlpAPI.INSTANCE.GetExtendedTcpTable(null,size,false,2,3,0);
   if(first!=122&&first!=0)return false;int bytes=size.getValue();if(bytes<4||bytes>4*1024*1024)return false;
   try(var memory=new Memory(bytes)){
    int rc=IPHlpAPI.INSTANCE.GetExtendedTcpTable(memory,size,false,2,3,0);if(rc==122)continue;if(rc!=0||size.getValue()>bytes)return false;
    int rows=memory.getInt(0),rowSize=new IPHlpAPI.MIB_TCPROW_OWNER_PID().size();if(rows<=0||rows>(bytes-4)/rowSize)return false;
    var table=new IPHlpAPI.MIB_TCPTABLE_OWNER_PID(memory);return rowsOwned(table.table,port,pid);
   }
  }return false;
 }
}