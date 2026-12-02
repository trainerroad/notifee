package app.notifee.core;

/*
 * Copyright (c) 2016-present Invertase Limited & Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this library except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

import android.net.Uri;
import app.notifee.core.model.NotificationAndroidModel;
import app.notifee.core.model.NotificationAndroidPressActionModel;
import app.notifee.core.model.NotificationModel;

/**
 * The data Uri that says which notification, and which of its actions, a PendingIntent is for.
 *
 * <p>Android matches a PendingIntent to an existing record by request code and {@link
 * android.content.Intent#filterEquals}, which compares the data Uri and ignores extras. With the
 * identity in the Uri, displaying a notification again updates the records it already has rather
 * than adding new ones until the OS refuses the app any more, and two of these intents share a
 * record only when their Uris are equal, where a request code hashed from the same values could
 * collide.
 */
final class PendingIntentIdentity {
  static final int REQUEST_CODE = 0;

  private PendingIntentIdentity() {}

  static Uri forNotification(NotificationModel notification) {
    return notificationUri(notification).build();
  }

  /**
   * An action is identified by its pressAction id and its position together: the id, so that a
   * button a redisplay is about to replace never delivers the action taking its place, and the
   * position, because two actions may share an id and still carry different payloads.
   */
  static Uri forAction(
      NotificationModel notification, int index, NotificationAndroidPressActionModel pressAction) {
    Uri.Builder builder =
        notificationUri(notification).appendQueryParameter("action", String.valueOf(index));

    // Not getId(), which throws for an action that has always displayed without one.
    String pressActionId = pressAction.toBundle().getString("id");
    if (pressActionId != null) {
      builder.appendQueryParameter("pressAction", pressActionId);
    }

    return builder.build();
  }

  private static Uri.Builder notificationUri(NotificationModel notification) {
    Uri.Builder builder =
        new Uri.Builder()
            .scheme("notifee")
            .authority("notification")
            .appendQueryParameter("id", notification.getId());

    // A foreground service notification is posted without its tag, where one with the same id and
    // no tag would be: the tag is no part of which notification it is.
    NotificationAndroidModel android = notification.getAndroid();
    String tag = android.getAsForegroundService() ? null : android.getTag();
    if (tag != null) {
      builder.appendQueryParameter("tag", tag);
    }

    return builder;
  }
}
