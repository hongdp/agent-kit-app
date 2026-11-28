package com.tagkit.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the terminal of an agent that the agent service keeps running. */
final class AgentOutput {

    /** The address Antigravity CLI prints for driving it from a browser. */
    private static final Pattern BROWSER_LINK = Pattern.compile("https://antigravity\\.google(?:\\.com)?/r/[\\w-]+");

    private AgentOutput() {}

    /**
     * Whether the agent is asking if the folder it was started in can be trusted, as
     * "claude remote-control" does the first time: "Trust /path/to/folder? [y/N]".
     * Only a question about exactly this folder counts.
     */
    static boolean asksToTrust(String screen, String folder) {
        return screen.contains("Trust " + folder + "? [y/N]");
    }

    /** The address for driving the agent from a browser, or null if it has printed none. */
    static String browserLink(String screen) {
        String found = null;
        Matcher matcher = BROWSER_LINK.matcher(screen);
        while (matcher.find()) found = matcher.group();
        return found;
    }

    /** The last lines on the terminal that say something. */
    static String lastLines(String screen, int count) {
        List<String> lines = new ArrayList<>();
        for (String line : screen.split("\n")) {
            line = line.trim();
            if (!line.isEmpty()) lines.add(line);
        }
        StringBuilder last = new StringBuilder();
        for (String line : lines.subList(Math.max(0, lines.size() - count), lines.size())) {
            if (last.length() > 0) last.append('\n');
            last.append(line);
        }
        return last.toString();
    }

    /**
     * How long to wait before starting an agent again after it has ended, so that one
     * that cannot run does not spin: 5 s, 15 s, 45 s, then every 2 min 15 s.
     *
     * @param failures how many times in a row it has ended soon after starting
     */
    static long restartDelayMs(int failures) {
        long delay = 5_000;
        for (int i = 1; i < Math.min(failures, 4); i++) delay *= 3;
        return delay;
    }

}
