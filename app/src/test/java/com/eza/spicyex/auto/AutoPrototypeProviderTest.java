package com.eza.spicyex.auto;

import android.os.Bundle;
import android.os.SystemClock;
import com.eza.spicyex.BuildStamp;
import com.eza.spicyex.Settings;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoPrototypeProviderTest {
    @After public void restoreClock() { SystemClock.setElapsedRealtimeForTest(1000); }

    @Test public void hotCallsOmitStringifiedHostAndDisplaySettingsWhileKeepingLightweightFields() {
        SystemClock.setElapsedRealtimeForTest(5000);
        AtomicBoolean persisted = new AtomicBoolean();
        AtomicInteger notifications = new AtomicInteger();
        AutoPrototypeProvider.Core core = new AutoPrototypeProvider.Core(persisted::set, notifications::incrementAndGet);

        Bundle config = new Bundle();
        config.putBoolean("enabled", true);
        config.putString(Settings.AUTO_SECONDARY_TEXT.key, "Both");
        config.putBoolean(Settings.AUTO_DUET.key, true);
        Bundle configReply = core.call("configure", null, config, false, true, false);
        assertTrue(persisted.get());
        assertTrue(configReply.getBoolean("enabled"));
        assertFalse(configReply.containsKey("host"));
        assertFalse(configReply.containsKey("displaySettings"));

        Bundle hostStatus = new Bundle();
        hostStatus.putBoolean("connected", true);
        hostStatus.putString("surface", "player-full");
        Bundle hostReply = core.call("host", null, hostStatus, false, false, true);
        assertEquals(1, notifications.get());
        assertTrue(hostReply.getBoolean("hostActive"));
        assertEquals(BuildStamp.FULL, hostReply.getString("moduleBuild"));
        assertFalse(hostReply.containsKey("host"));
        assertFalse(hostReply.containsKey("displaySettings"));

        Bundle packet = samplePacket(5000);
        Bundle publishReply = core.call("publish", null, packet, false, true, false);
        assertTrue(publishReply.getBoolean("enabled"));
        assertTrue(publishReply.getBoolean("hostActive"));
        assertTrue(publishReply.getBoolean("hasLyrics"));
        assertEquals(1, publishReply.getInt("lineIndex"));
        assertEquals(18500L, publishReply.getLong("lastVocalEndMs"));
        assertFalse(publishReply.containsKey("host"));
        assertFalse(publishReply.containsKey("displaySettings"));

        Bundle stateReply = core.call("state", null, null, false, false, true);
        assertTrue(stateReply.getBoolean("enabled"));
        assertTrue(stateReply.getBoolean("hostActive"));
        assertFalse(stateReply.getBoolean("stress"));
        assertEquals(BuildStamp.FULL, stateReply.getString("moduleBuild"));
        assertFalse(stateReply.containsKey("host"));
        assertFalse(stateReply.containsKey("displaySettings"));
        Bundle delivered = stateReply.getBundle("state");
        assertNotNull(delivered);
        assertEquals("active line", delivered.getString("line"));
        assertEquals("Both", delivered.getString(Settings.AUTO_SECONDARY_TEXT.key));
        assertTrue(delivered.getBoolean(Settings.AUTO_DUET.key));
    }

    @Test public void statusAndDebugShellCallsIncludeStringifiedHostAndDisplaySettings() {
        SystemClock.setElapsedRealtimeForTest(5000);
        AutoPrototypeProvider.Core core = new AutoPrototypeProvider.Core(on -> { }, () -> { });

        Bundle hostStatus = new Bundle();
        hostStatus.putBoolean("connected", true);
        core.call("host", null, hostStatus, false, false, true);

        Bundle enableReply = core.call("enable", "true", null, true, false, false);
        assertTrue(enableReply.getBoolean("enabled"));
        assertNotNull(enableReply.getString("host"));
        assertNotNull(enableReply.getString("displaySettings"));

        Bundle stressReply = core.call("stress", "true", null, true, false, false);
        assertTrue(stressReply.getBoolean("stress"));
        assertNotNull(stressReply.getString("host"));
        assertNotNull(stressReply.getString("displaySettings"));

        Bundle notifyReply = core.call("notify", null, null, true, false, false);
        assertNotNull(notifyReply.getString("host"));
        assertNotNull(notifyReply.getString("displaySettings"));

        Bundle statusReply = core.call("status", null, null, true, false, false);
        assertTrue(statusReply.getBoolean("enabled"));
        assertTrue(statusReply.getBoolean("hostActive"));
        assertTrue(statusReply.getBoolean("stress"));
        assertNotNull(statusReply.getString("host"));
        assertNotNull(statusReply.getString("displaySettings"));
    }

    @Test public void untrustedOrWrongRoleCallersStayRejected() {
        AutoPrototypeProvider.Core core = new AutoPrototypeProvider.Core(on -> { }, () -> { });
        assertThrows(SecurityException.class, () -> core.call("status", null, null, false, false, false));
        assertThrows(SecurityException.class, () -> core.call("publish", null, samplePacket(1000), false, false, true));
        assertThrows(SecurityException.class, () -> core.call("host", null, new Bundle(), false, true, false));
        assertThrows(SecurityException.class, () -> core.call("configure", null, new Bundle(), true, false, false));
    }

    private static Bundle samplePacket(long sampledAt) {
        Bundle packet = new Bundle();
        packet.putString("trackUri", "spotify:track:provider");
        packet.putInt("generation", 4);
        packet.putBoolean("playing", true);
        packet.putDouble("playbackRate", 1.0);
        packet.putLong("sampledAt", sampledAt);
        packet.putLong("positionMs", 4000);
        packet.putBoolean("documentResolved", true);
        packet.putBoolean("hasSyncedLyrics", true);
        packet.putLong("firstVocalStartMs", 1000);
        packet.putLong("lastVocalEndMs", 18500);
        packet.putInt("lineIndex", 1);
        packet.putString("line", "active line");
        packet.putLong("lineStartMs", 3000);
        packet.putLong("lineEndMs", 6000);
        packet.putBoolean("lineLevelSync", true);
        packet.putString("presentation", "lyric");
        return packet;
    }
}
