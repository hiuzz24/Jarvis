package dev.jarvis.server.chat;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowTest {
    @Test void boundedPlainTextOnly(){
        var raw=new WorkflowController.Spec("Study","  first  \n second ","TIME","08:30",true);
        assertEquals("first\nsecond",WorkflowController.validate(raw).command());
        for(var cmd:new String[]{"", "a\nb\nc\nd\ne\nf", "password: hunter2","x".repeat(201)})
            assertThrows(ResponseStatusException.class,()->WorkflowController.validate(new WorkflowController.Spec("Study",cmd,"MANUAL","",true)));
        for(var trigger:new String[]{"TIME","APP","SHELL","MANUAL","ONLINE"})
            assertThrows(ResponseStatusException.class,()->WorkflowController.validate(new WorkflowController.Spec("Study","test",trigger,"25:61".repeat(15),true)));
    }
}
