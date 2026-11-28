package android.content;

import android.net.Uri;

/** JVM-only intent fixture: explicit components and package broadcast fields. */
public class Intent {
    public static final String ACTION_PACKAGE_ADDED = "android.intent.action.PACKAGE_ADDED";
    public static final String ACTION_PACKAGE_REPLACED = "android.intent.action.PACKAGE_REPLACED";
    public static final String ACTION_PACKAGE_REMOVED = "android.intent.action.PACKAGE_REMOVED";
    public static final int FLAG_GRANT_READ_URI_PERMISSION = 1;

    private ComponentName component;
    private String action;
    private Uri data;

    public Intent() { }

    public Intent(String action) {
        this.action = action;
    }

    public Intent(String action, Uri data) {
        this.action = action;
        this.data = data;
    }

    public Intent setComponent(ComponentName name) {
        component = name;
        return this;
    }

    public ComponentName getComponent() { return component; }

    public Intent setAction(String action) {
        this.action = action;
        return this;
    }

    public String getAction() { return action; }

    public Intent setData(Uri data) {
        this.data = data;
        return this;
    }

    public Uri getData() { return data; }
}
