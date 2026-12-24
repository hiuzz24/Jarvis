package dev.jarvis.server.chat;
import org.junit.jupiter.api.*;import org.junit.jupiter.api.io.TempDir;import java.nio.file.*;import java.io.*;import static org.junit.jupiter.api.Assertions.*;
class CampaignRequestLedgerTest {
 @TempDir Path dir;
 @Test void reservationsPersistAcrossInstancesAndExhaustWithoutReset()throws Exception{
  var p=dir.resolve("ledger.ndjson");Files.writeString(p,"{\"usedBefore\":100,\"totalCap\":102}\n");
  assertEquals(101,new CampaignRequestLedger(p,100,102).reserve("unit"));assertEquals(102,new CampaignRequestLedger(p,100,102).reserve("unit"));
  String before=Files.readString(p);assertThrows(IOException.class,()->new CampaignRequestLedger(p,100,102).reserve("unit"));assertEquals(before,Files.readString(p));
 }
 @Test void missingCorruptOrUnapprovedCapCannotReserve()throws Exception{
  var p=dir.resolve("ledger.ndjson");assertThrows(IOException.class,()->new CampaignRequestLedger(p,100,228).reserve("unit"));
  for(String text:new String[]{"{\"usedBefore\":100,\"totalCap\":140}","{\"usedBefore\":100,\"totalCap\":140}\n{\"ordinal\":102}\n","{\"usedBefore\":100,\"totalCap\":140}\n"}){Files.writeString(p,text);assertThrows(IOException.class,()->new CampaignRequestLedger(p,100,228).reserve("unit"));assertEquals(text,Files.readString(p));}
 }
 @Test void validExtensionPreservesHistory()throws Exception{
  var p=dir.resolve("ledger.ndjson");Files.writeString(p,"{\"usedBefore\":100,\"totalCap\":101}\n{\"ordinal\":101}\n{\"kind\":\"authorization_extension\",\"previousCap\":101,\"usedAtAuthorization\":101,\"totalCap\":102,\"authorization\":\"Owner test\"}\n");assertEquals(102,new CampaignRequestLedger(p,100,102).reserve("unit"));
 }
}
