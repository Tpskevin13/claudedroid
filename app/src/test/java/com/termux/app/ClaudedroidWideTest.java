package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import com.termux.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

/** v3.9: on a tablet, or with the phone on its side, the list of chats stays next to the chat. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class, qualifiers = "w400dp-h850dp-port")
public class ClaudedroidWideTest {

    private final Context mContext = RuntimeEnvironment.getApplication();

    @Before
    public void setUp() {
        ClaudedroidTutorial.setDone(mContext, true);
    }

    @After
    public void tearDown() {
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sInstance", null);
        ClaudedroidLocale.set(mContext, null);
    }

    private static void turn(ActivityController<ClaudedroidChatActivity> screen, String qualifiers) {
        RuntimeEnvironment.setQualifiers(qualifiers);
        android.content.res.Configuration turned = new android.content.res.Configuration(RuntimeEnvironment.getApplication().getResources().getConfiguration());
        turned.setLocale(screen.get().getResources().getConfiguration().locale); // or it would be made again, in another language
        screen.configurationChange(turned);
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    @Test
    public void turningThePhone() {
        for (String language : new String[]{null, "es"}) { // a chosen language has its own resources: they turn too
            ClaudedroidLocale.set(mContext, language);
            RuntimeEnvironment.setQualifiers("w400dp-h850dp-port");
            ActivityController<ClaudedroidChatActivity> screen = Robolectric.buildActivity(ClaudedroidChatActivity.class).setup();
            ClaudedroidChatActivity activity = screen.get();
            View menu = activity.findViewById(R.id.claudedroid_drawer), side = activity.findViewById(R.id.claudedroid_chat_side);
            View list = activity.findViewById(R.id.claudedroid_chat_list), button = activity.findViewById(R.id.claudedroid_chat_menu);
            assertEquals(View.GONE, side.getVisibility());
            assertFalse(activity.mMenu.isOpen());
            androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.claudedroid_chat_drawer);
            int padding = list.getPaddingStart();

            drawer.openDrawer(androidx.core.view.GravityCompat.START, false); // open over the chat when the phone is turned
            assertTrue(activity.mMenu.isOpen());
            turn(screen, "w850dp-h400dp-land");
            assertEquals(side, menu.getParent());
            assertEquals(View.VISIBLE, side.getVisibility());
            assertEquals(View.VISIBLE, menu.getVisibility());
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, menu.getImportantForAccessibility());
            assertTrue(activity.mMenu.isOpen());
            assertEquals("550 dp are not too many", padding, list.getPaddingStart());
            assertFalse("back is for the chat", activity.mMenu.onBack());

            button.performClick(); // hidden
            assertEquals(View.GONE, side.getVisibility());
            assertTrue("850 dp are", list.getPaddingStart() > padding);
            turn(screen, "w400dp-h850dp-port");
            turn(screen, "w850dp-h400dp-land");
            assertEquals("it stays hidden", View.GONE, side.getVisibility());
            button.performClick();
            assertEquals(View.VISIBLE, side.getVisibility());

            turn(screen, "w400dp-h850dp-port");
            assertEquals(drawer, menu.getParent());
            assertEquals(padding, list.getPaddingStart());
            assertFalse(activity.mMenu.isOpen());
            drawer.openDrawer(androidx.core.view.GravityCompat.START, false);
            assertTrue(activity.mMenu.isOpen());
            screen.pause().stop().destroy();
        }
    }

    /** With the phone on its side there are 400 dp: the actions and the settings left none for the chats. */
    @Test
    public void aLowScreenShowsTheChats() {
        ActivityController<ClaudedroidChatActivity> screen = Robolectric.buildActivity(ClaudedroidChatActivity.class).setup();
        ClaudedroidChatActivity activity = screen.get();
        View menu = activity.findViewById(R.id.claudedroid_drawer), rows = activity.findViewById(R.id.claudedroid_drawer_rows);
        View top = activity.findViewById(R.id.claudedroid_drawer_top), bottom = activity.findViewById(R.id.claudedroid_drawer_bottom);
        View recent = activity.findViewById(R.id.claudedroid_drawer_recent), scroll = activity.findViewById(R.id.claudedroid_drawer_scroll);
        java.util.List<View> tall = children(menu);
        turn(screen, "w850dp-h400dp-land");
        for (View part : new View[]{top, bottom, recent}) assertEquals(rows, part.getParent());
        assertEquals("the chats are the last", activity.findViewById(R.id.claudedroid_drawer_chats), children(rows).get(3));
        assertEquals(View.GONE, activity.findViewById(R.id.claudedroid_drawer_line).getVisibility());
        menu.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(376, View.MeasureSpec.EXACTLY));
        assertTrue("they have room: " + scroll.getMeasuredHeight(), scroll.getMeasuredHeight() > 280);
        turn(screen, "w400dp-h850dp-port");
        assertEquals("as it was", tall, children(menu));
        assertEquals(View.VISIBLE, activity.findViewById(R.id.claudedroid_drawer_line).getVisibility());
        turn(screen, "w1200dp-h800dp-land"); // a tablet has room for everything
        assertEquals(tall, children(menu));
        screen.pause().stop().destroy();
    }

    private static java.util.List<View> children(View group) {
        java.util.List<View> children = new java.util.ArrayList<>();
        for (int i = 0; i < ((android.view.ViewGroup) group).getChildCount(); i++) children.add(((android.view.ViewGroup) group).getChildAt(i));
        return children;
    }

    @Test
    public void bubblesFollowTheWidth() {
        ActivityController<ClaudedroidChatActivity> screen = Robolectric.buildActivity(ClaudedroidChatActivity.class).setup();
        ClaudedroidChatActivity activity = screen.get();
        ClaudedroidChat.Item item = new ClaudedroidChat.Item(ClaudedroidChat.Type.USER, "hola");
        ClaudedroidChat.get(mContext).getItems().add(item);
        activity.mMessages.rebuild();
        TextView bubble = find(activity.findViewById(R.id.claudedroid_chat_list), "hola");
        assertNotNull(bubble);
        assertEquals(320, bubble.getMaxWidth());
        turn(screen, "w1200dp-h800dp-land");
        assertEquals("of the column", 760 * 8 / 10, bubble.getMaxWidth());
        assertTrue("sharing is there with the first message", find(activity.findViewById(R.id.claudedroid_drawer), activity.getString(R.string.claudedroid_export_current)) != null);
        screen.pause().stop().destroy();
    }

    private static TextView find(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (!(view instanceof android.view.ViewGroup)) return null;
        for (int i = 0; i < ((android.view.ViewGroup) view).getChildCount(); i++) {
            TextView found = find(((android.view.ViewGroup) view).getChildAt(i), text);
            if (found != null) return found;
        }
        return null;
    }
}
