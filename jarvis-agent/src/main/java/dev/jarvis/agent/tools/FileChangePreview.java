package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.*;import java.nio.file.attribute.BasicFileAttributes;import java.io.*;import java.util.*;import java.util.function.BooleanSupplier;

/** A snapshot to review, never a permit or mutation executor. No rename/delete/write methods. */
final class FileChangePreview {
    private FileChangePreview(){}
    static JsonNode prepare(Path root,String rootKey,String changes,BooleanSupplier permit)throws IOException {
        WindowsTools.check(permit);if(!ToolCatalog.validFilePreviewChanges(changes))throw new ToolFailure(Error.INVALID_ARGUMENTS);
        Path realRoot=root.toRealPath();var plan=dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(changes);var entries=WindowsTools.JSON.arrayNode();
        for(var change:plan){WindowsTools.check(permit);String source=change.path("path").asText(),op=change.path("operation").asText();Path file=WindowsFiles.checked(realRoot,source);var before=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!before.isRegularFile())throw new ToolFailure(Error.FILE_TYPE_BLOCKED);if(before.size()>TextChunks.MAX_BYTES)throw new ToolFailure(Error.RESPONSE_TOO_LARGE);
            byte[] bytes;try(var channel=Files.newByteChannel(file,Set.of(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS));var in=java.nio.channels.Channels.newInputStream(channel)){bytes=TextChunks.readBounded(in);}
            WindowsTools.check(permit);Path checked=WindowsFiles.checked(realRoot,source);var after=Files.readAttributes(checked,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!Objects.equals(before.fileKey(),after.fileKey())||before.size()!=after.size()||bytes.length!=after.size()||!before.lastModifiedTime().equals(after.lastModifiedTime())||!Files.isSameFile(file,checked))throw new ToolFailure(Error.ACCESS_DENIED);
            String destination="";boolean collision=false;
            if(op.equals("rename")){destination=change.path("to").asText().replace('\\','/');var target=Path.of(destination);Path parent=target.getParent()==null?realRoot:WindowsFiles.checked(realRoot,target.getParent().toString());Path to=parent.resolve(target.getFileName());collision=Files.exists(to,LinkOption.NOFOLLOW_LINKS);if(collision)WindowsFiles.checked(realRoot,destination);}
            String sha;try{sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
            entries.addObject().put("operation",op).put("path",source.replace('\\','/')).put("to",destination).put("sha256",sha).put("sizeBytes",after.size()).put("modifiedAt",after.lastModifiedTime().toInstant().toString()).put("collision",collision);
        }
        WindowsTools.check(permit);var out=WindowsTools.JSON.objectNode().put("status","PREVIEW_ONLY").put("root",rootKey).put("manifestHash",ToolCatalog.filePreviewHash(rootKey,entries)).put("applied",false).put("executionAvailable",false);out.set("entries",entries);
        if(!ToolCatalog.validOutput("file_preview",out))throw new ToolFailure(Error.RESPONSE_TOO_LARGE);return out;
    }
}
