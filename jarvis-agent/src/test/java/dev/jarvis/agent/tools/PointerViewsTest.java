package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowTransition;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PointerViewsTest {
    private final EmergencyStopArbiter guard = new EmergencyStopArbiter();
    private final PointerViews views = new PointerViews(guard);
    private static final String BID = "win_1111222233334444", SID = "uia_1111222233334444";
    private final Map<String,String> click = Map.of("binding_id", BID, "snapshot_id", SID, "ref","u1",
            "action","click","effect_class","LOCAL_UI","x","20","y","32");

    private void record(long epoch) {
        views.capture(WindowsTools.JSON.objectNode().put("status","CAPTURED").put("bindingId",BID)
                .put("snapshotId",SID), epoch);
    }

    @Test void onlyARealScrollMakesTheOldPixelsStaleAndTheRefusalIsRecoverable() {
        record(0);
        guard.onMouseEvent(EmergencyStopArbiter.MouseKind.MOVE, 444, 999, 0, false, 31);
        guard.onMouseEvent(EmergencyStopArbiter.MouseKind.WHEEL, 0, 0, EmergencyStopArbiter.NEXA_INJECTED_TAG, true, 32);
        assertTrue(views.current(click));
        guard.onMouseEvent(EmergencyStopArbiter.MouseKind.WHEEL, 0, 0, 0, false, 33);
        assertFalse(views.current(click));
        var out = PointerViews.stale(click);
        assertTrue(WindowTransition.refusedBeforeInput(out));
        assertTrue(ToolCatalog.validOutput("window_input_action",out));
        assertFalse(guard.isStopped());
        assertTrue(views.current(Map.of("action","click","ref","u1"))); // live UIA hit test
        assertTrue(views.current(Map.of("action","type","ref","u1")));
        assertTrue(views.current(Map.of("action","scroll","ref","u1")));
        record(0); // scroll raced the capture
        assertFalse(views.current(click));
        record(guard.scrollEpoch());
        assertTrue(views.current(click));
        var other = new java.util.HashMap<>(click);
        other.put("snapshot_id","uia_2222333344445555");
        assertFalse(views.current(other));
        other.put("snapshot_id",SID);
        other.put("binding_id","win_2222333344445555");
        assertFalse(views.current(other));
    }

    @Test void scrollRacingTheLastPermitCheckDoesNotSendAnOldPixelPress() {
        for (String action : new String[]{"click","right_click","double_click","drag","hover"}) {
            var args = new java.util.HashMap<>(click);
            args.put("action",action);
            record(guard.scrollEpoch());
            assertTrue(views.current(args));
            var permit = views.untilDispatch(args, () -> {
                guard.onMouseEvent(EmergencyStopArbiter.MouseKind.WHEEL,0,0,0,false,555);
                return true;
            });
            assertFalse(permit.getAsBoolean());
            assertFalse(guard.isStopped());
            assertFalse(views.untilDispatch(args,()->false).getAsBoolean());
        }
    }
}
