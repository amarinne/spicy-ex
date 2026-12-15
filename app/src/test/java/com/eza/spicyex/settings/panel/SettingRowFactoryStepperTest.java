package com.eza.spicyex.settings.panel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.Settings;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** The stepper draft: debounced commits, flush on close, and resync after outside writes. */
public class SettingRowFactoryStepperTest {
    private final Settings.IntegerSetting setting = Settings.SYNC_OFFSET_MS;
    private final int[] stored = {0};
    private final List<Integer> saves = new ArrayList<>();
    private final String[] shown = {null};
    private final List<Runnable> queued = new ArrayList<>();
    private final SettingRowFactory.Stepper stepper = new SettingRowFactory.Stepper(setting,
            () -> stored[0],
            value -> {
                stored[0] = value;
                saves.add(value);
            },
            text -> shown[0] = text,
            new SettingRowFactory.Stepper.Clock() {
                @Override public void post(Runnable action, long delayMs) {
                    assertEquals(SettingRowFactory.Stepper.COMMIT_DELAY_MS, delayMs);
                    queued.add(action);
                }

                @Override public void cancel(Runnable action) {
                    queued.remove(action);
                }
            });

    @Test
    public void ticksShowAtOnceAndCommitOnceAfterTheLastTick() {
        stepper.adjust(setting.stepValue);
        stepper.adjust(setting.stepValue);
        assertEquals(SettingLabels.formatStepper(setting, 2 * setting.stepValue), shown[0]);
        assertTrue("nothing writes before the debounce", saves.isEmpty());
        assertEquals(1, queued.size());
        queued.remove(0).run();
        assertEquals(List.of(2 * setting.stepValue), saves);
    }

    @Test
    public void flushSavesAQueuedTickWhenThePanelCloses() {
        stepper.adjust(-setting.stepValue);
        stepper.flush();
        assertEquals(List.of(-setting.stepValue), saves);
        assertTrue("the debounced commit is cancelled", queued.isEmpty());
        stepper.flush();
        assertEquals("a second flush writes nothing", 1, saves.size());
    }

    @Test
    public void syncReadsAnOutsideResetIntoTheDraft() {
        stepper.adjust(setting.stepValue);
        stepper.flush();
        stored[0] = 0; // "Reset lyrics sync"
        stepper.sync();
        assertEquals(SettingLabels.formatStepper(setting, 0), shown[0]);
        stepper.adjust(setting.stepValue);
        queued.remove(0).run();
        assertEquals("the next tick starts from the reset value",
                Integer.valueOf(setting.stepValue), saves.get(saves.size() - 1));
    }

    @Test
    public void ticksClampToTheSettingRange() {
        for (int i = 0; i < (setting.maxValue / setting.stepValue) + 5; i++) {
            stepper.adjust(setting.stepValue);
        }
        stepper.flush();
        assertEquals(Integer.valueOf(setting.maxValue), saves.get(0));
    }

    @Test
    public void flushWithoutATickWritesNothing() {
        stepper.flush();
        assertTrue(saves.isEmpty());
        assertNull(shown[0]);
    }
}
