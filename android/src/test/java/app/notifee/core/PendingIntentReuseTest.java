package app.notifee.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import app.notifee.core.event.NotificationEvent;
import app.notifee.core.model.NotificationModel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.shadows.ShadowPendingIntent;

/**
 * Displays notifications through {@link NotificationManager} and reads back the PendingIntents the
 * posted notification carries. Below Android 12 they all come from {@link ReceiverService}; from
 * Android 12 the press and action intents come from {@link NotificationPendingIntent}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {Build.VERSION_CODES.R, Build.VERSION_CODES.UPSIDE_DOWN_CAKE})
public class PendingIntentReuseTest {
  private Context context;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    ContextHolder.setApplicationContext(context);
  }

  @Test
  public void redisplay_reusesEveryRecord_andRefreshesItsExtras() throws Exception {
    Notification first = display(notification("workout", null, "0:01", action("pause")));
    Notification second = display(notification("workout", null, "0:02", action("pause")));

    assertEquals(
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S, shadowOf(first.contentIntent).isActivity());

    List<PendingIntent> firstIntents = intentsOf(first);
    List<PendingIntent> secondIntents = intentsOf(second);
    assertEquals(3, firstIntents.size());

    for (int i = 0; i < firstIntents.size(); i++) {
      assertTrue(isSameRecord(firstIntents.get(i), secondIntents.get(i)));
      assertEquals(firstIntents.get(i), secondIntents.get(i));
      assertEquals("0:02", bodyDeliveredBy(secondIntents.get(i)));
    }
  }

  @Test
  public void intentsOfOneNotification_areDistinct() throws Exception {
    Bundle sameIdOtherPayload = action("open");
    sameIdOtherPayload.getBundle("pressAction").putString("mainComponent", "other");

    Notification displayed =
        display(
            notification(
                "workout", null, "body", action("open"), sameIdOtherPayload, action("skip")));

    assertAllDistinct(intentsOf(displayed));
    assertEquals("other", pressActionDeliveredBy(displayed.actions[1]).getString("mainComponent"));
    assertEquals("skip", pressActionDeliveredBy(displayed.actions[2]).getString("id"));
  }

  @Test
  public void actionReplacedAtItsPosition_keepsItsOwnRecord() throws Exception {
    Notification paused = display(notification("workout", null, "body", action("resume")));
    Notification running = display(notification("workout", null, "body", action("pause")));

    assertFalse(isSameRecord(paused.actions[0].actionIntent, running.actions[0].actionIntent));
    assertEquals("resume", pressActionDeliveredBy(paused.actions[0]).getString("id"));
  }

  @Test
  public void actionWithoutAPressActionId_isStillDisplayed() throws Exception {
    Bundle withoutId = action("open");
    withoutId.getBundle("pressAction").remove("id");

    Notification displayed = display(notification("workout", null, "body", withoutId));

    assertAllDistinct(intentsOf(displayed));
  }

  @Test
  public void differentNotifications_shareNoRecord() throws Exception {
    // "Aa" and "BB" have the same hashCode, which is the id Android knows a notification by.
    assertEquals("Aa".hashCode(), "BB".hashCode());

    List<PendingIntent> all = new ArrayList<>();
    all.addAll(intentsOf(display(notification("Aa", null, "body", action("open")))));
    all.addAll(intentsOf(display(notification("BB", null, "body", action("open")))));
    all.addAll(intentsOf(display(notification("Aa", "tag", "body", action("open")))));
    all.addAll(intentsOf(display(notification("Aa", "", "body", action("open")))));

    assertEquals(12, all.size());
    assertAllDistinct(all);
  }

  @Test
  public void redisplayThatFails_leavesTheDisplayedNotificationItsOwnPayload() throws Exception {
    Notification displayed = display(notification("workout", null, "0:01", action("pause")));

    Bundle unbuildable = notification("workout", null, "0:02", action("pause"));
    Bundle style = new Bundle();
    style.putString("type", "not a style type");
    unbuildable.getBundle("android").putBundle("style", style);

    try {
      NotificationManager.displayNotification(model(unbuildable), null).get(10, TimeUnit.SECONDS);
      fail("the notification was displayed");
    } catch (ExecutionException expected) {
      // A style type nothing reads fails the build.
    }

    for (PendingIntent intent : intentsOf(displayed)) {
      assertEquals("0:01", bodyDeliveredBy(intent));
    }
  }

  @Test
  public void foregroundServiceNotification_isIdentifiedWithoutItsTag() {
    // It is posted as the notification with its id and no tag, whatever its own tag.
    Bundle foregroundService = notification("workout", "tag", "body");
    foregroundService.getBundle("android").putBoolean("asForegroundService", true);

    assertEquals(
        PendingIntentIdentity.forNotification(model(notification("workout", null, "body"))),
        PendingIntentIdentity.forNotification(model(foregroundService)));
    assertNotEquals(
        PendingIntentIdentity.forNotification(model(notification("workout", "tag", "body"))),
        PendingIntentIdentity.forNotification(model(foregroundService)));
  }

  @Test
  public void identity_cannotBeForgedByReservedCharacters() {
    assertNotEquals(
        PendingIntentIdentity.forNotification(model(notification("a&tag=b", null, "body"))),
        PendingIntentIdentity.forNotification(model(notification("a", "b", "body"))));

    NotificationModel workout = model(notification("workout", null, "body", action("1&x=y")));
    assertNotEquals(
        PendingIntentIdentity.forAction(
            workout, 0, workout.getAndroid().getActions().get(0).getPressAction()),
        PendingIntentIdentity.forAction(
            model(notification("workout", null, "body", action("1"))),
            0,
            model(notification("workout", null, "body", action("1")))
                .getAndroid()
                .getActions()
                .get(0)
                .getPressAction()));
  }

  @Test
  @Config(sdk = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
  public void pressIntentThatGainsALaunchActivity_isASeparateRecord() throws Exception {
    ComponentName launcher = new ComponentName(context, "app.notifee.core.TestLauncherActivity");
    IntentFilter launcherFilter = new IntentFilter(Intent.ACTION_MAIN);
    launcherFilter.addCategory(Intent.CATEGORY_LAUNCHER);
    ShadowPackageManager packageManager = shadowOf(context.getPackageManager());
    packageManager.addActivityIfNotPresent(launcher);
    packageManager.addIntentFilterForActivity(launcher, launcherFilter);

    Bundle receiverOnly = notification("workout", null, "body");
    Bundle withLaunch = notification("workout", null, "body");
    withLaunch.getBundle("android").getBundle("pressAction").putString("mainComponent", "main");

    PendingIntent receiverOnlyIntent = display(receiverOnly).contentIntent;
    PendingIntent withLaunchIntent = display(withLaunch).contentIntent;

    assertFalse(isSameRecord(receiverOnlyIntent, withLaunchIntent));
    assertEquals(1, shadowOf(receiverOnlyIntent).getSavedIntents().length);
    assertEquals(2, shadowOf(withLaunchIntent).getSavedIntents().length);
    assertEquals(
        Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP,
        keyIntent(withLaunchIntent).getFlags());
  }

  @Test
  public void pressAndActionPress_withOneIdentity_areSeparateActivityRecords() {
    Bundle notification = notification("workout", null, "body");
    Uri identity = PendingIntentIdentity.forNotification(model(notification));
    String[] extraKeys = {"notification"};

    PendingIntent press =
        NotificationPendingIntent.createIntent(
            1, identity, null, NotificationEvent.TYPE_PRESS, extraKeys, notification);
    PendingIntent actionPress =
        NotificationPendingIntent.createIntent(
            1, identity, null, NotificationEvent.TYPE_ACTION_PRESS, extraKeys, notification);

    assertFalse(isSameRecord(press, actionPress));
  }

  private Notification display(Bundle notification) throws Exception {
    NotificationModel model = model(notification);
    NotificationManager.displayNotification(model, null).get(10, TimeUnit.SECONDS);

    Notification displayed =
        shadowOf(context.getSystemService(android.app.NotificationManager.class))
            .getNotification(model.getAndroid().getTag(), model.getHashCode());
    assertNotNull(displayed);
    return displayed;
  }

  private static NotificationModel model(Bundle notification) {
    return NotificationModel.fromBundle(notification);
  }

  private static Bundle notification(String id, String tag, String body, Bundle... actions) {
    Bundle pressAction = new Bundle();
    pressAction.putString("id", "default");

    Bundle android = new Bundle();
    android.putString("channelId", "channel");
    android.putBundle("pressAction", pressAction);
    if (tag != null) {
      android.putString("tag", tag);
    }
    if (actions.length > 0) {
      android.putParcelableArrayList("actions", new ArrayList<>(Arrays.asList(actions)));
    }

    Bundle notification = new Bundle();
    notification.putString("id", id);
    notification.putString("body", body);
    notification.putBundle("android", android);
    return notification;
  }

  private static Bundle action(String pressActionId) {
    Bundle pressAction = new Bundle();
    pressAction.putString("id", pressActionId);

    Bundle action = new Bundle();
    action.putString("title", pressActionId);
    action.putBundle("pressAction", pressAction);
    return action;
  }

  /** The delete intent, the press intent, then each action's intent. */
  private static List<PendingIntent> intentsOf(Notification notification) {
    List<PendingIntent> intents = new ArrayList<>();
    intents.add(notification.deleteIntent);
    intents.add(notification.contentIntent);
    if (notification.actions != null) {
      for (Notification.Action action : notification.actions) {
        intents.add(action.actionIntent);
      }
    }
    return intents;
  }

  private static void assertAllDistinct(List<PendingIntent> intents) {
    for (int i = 0; i < intents.size(); i++) {
      for (int j = i + 1; j < intents.size(); j++) {
        assertFalse(i + " and " + j, isSameRecord(intents.get(i), intents.get(j)));
        assertNotEquals(i + " and " + j, intents.get(i), intents.get(j));
      }
    }
  }

  /**
   * Android's own test for two PendingIntents being one record, spelled out so that the tests do
   * not depend on how closely Robolectric's shadow follows it: the same kind of target, the same
   * request code, and a last intent that is filterEquals.
   */
  private static boolean isSameRecord(PendingIntent a, PendingIntent b) {
    ShadowPendingIntent shadowA = shadowOf(a);
    ShadowPendingIntent shadowB = shadowOf(b);
    return shadowA.isActivity() == shadowB.isActivity()
        && shadowA.isService() == shadowB.isService()
        && shadowA.getRequestCode() == shadowB.getRequestCode()
        && keyIntent(a).filterEquals(keyIntent(b));
  }

  private static Intent keyIntent(PendingIntent pendingIntent) {
    Intent[] intents = shadowOf(pendingIntent).getSavedIntents();
    return intents[intents.length - 1];
  }

  private static String bodyDeliveredBy(PendingIntent pendingIntent) {
    return keyIntent(pendingIntent).getBundleExtra("notification").getString("body");
  }

  private static Bundle pressActionDeliveredBy(Notification.Action action) {
    return keyIntent(action.actionIntent).getBundleExtra("pressAction");
  }
}
