package tv.glass.launcher;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** {@link SleepTimer}: the choices and the time left the tile shows. */
public class SleepTimerTest {

    private static final long MIN = 60_000L;

    @Test public void choices_offThenFifteenMinutesToTwoHours() {
        assertEquals("[0, 15, 30, 45, 60, 90, 120]", java.util.Arrays.toString(SleepTimer.CHOICES));
    }

    @Test public void dueAt_isNowPlusTheChoice_offIsZero() {
        assertEquals(1_000L + 45 * MIN, SleepTimer.dueAt(45, 1_000L));
        assertEquals(0L, SleepTimer.dueAt(0, 1_000L));
        assertEquals(0L, SleepTimer.dueAt(-5, 1_000L));
    }

    @Test public void minutesLeft_roundsUp_soTheLastMinuteShowsOne() {
        long due = SleepTimer.dueAt(45, 0L);
        assertEquals(45, SleepTimer.minutesLeft(due, 0L));
        assertEquals(45, SleepTimer.minutesLeft(due, 1L));
        assertEquals(44, SleepTimer.minutesLeft(due, MIN));
        assertEquals(38, SleepTimer.minutesLeft(due, 7 * MIN));
        assertEquals(1, SleepTimer.minutesLeft(due, due - 1));
        assertEquals(0, SleepTimer.minutesLeft(due, due));
        assertEquals(0, SleepTimer.minutesLeft(due, due + MIN));
        assertEquals(0, SleepTimer.minutesLeft(0L, 5L));
    }

    @Test public void untilNextChange_landsOnTheMinuteTheTileChanges() {
        long due = 90_000L;   // 1.5 minutes from 0: shows 2
        assertEquals(2, SleepTimer.minutesLeft(due, 0L));
        long wait = SleepTimer.untilNextChange(due, 0L);
        assertEquals(30_000L, wait);
        assertEquals(1, SleepTimer.minutesLeft(due, wait));
        assertEquals(2, SleepTimer.minutesLeft(due, wait - 1));
        // Exactly a whole minute left: the next change is when it is due.
        assertEquals(MIN, SleepTimer.untilNextChange(MIN, 0L));
        assertEquals(-1L, SleepTimer.untilNextChange(0L, 0L));
        assertEquals(-1L, SleepTimer.untilNextChange(10L, 10L));
    }

    @Test public void checkedChoice_onlyThePagesValues() {
        assertEquals(90, SleepTimer.checkedChoice(90));
        assertEquals(0, SleepTimer.checkedChoice(0));
        assertEquals(0, SleepTimer.checkedChoice(20));
        assertEquals(0, SleepTimer.checkedChoice(-15));
    }
}
