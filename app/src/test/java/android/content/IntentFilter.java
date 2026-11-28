package android.content;

import java.util.ArrayList;
import java.util.List;

/** JVM fixture for receiver registration filters. */
public final class IntentFilter {
    public String action;
    public final List<String> actions = new ArrayList<>();
    public String scheme;
    public final List<String> schemeSpecificParts = new ArrayList<>();

    public IntentFilter() { }

    public IntentFilter(String action) {
        addAction(action);
    }

    public void addAction(String action) {
        if (this.action == null) this.action = action;
        actions.add(action);
    }

    public void addDataScheme(String scheme) { this.scheme = scheme; }

    public void addDataSchemeSpecificPart(String ssp, int type) {
        schemeSpecificParts.add(ssp);
    }
}
