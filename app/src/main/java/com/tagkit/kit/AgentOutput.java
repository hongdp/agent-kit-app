package com.tagkit.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the terminal of an agent that the agent service keeps running. */
final class AgentOutput {

    private static final Pattern SAYS_SOMETHING = Pattern.compile("[\\p{L}\\p{N}]");

    private AgentOutput() {}

    /**
     * Whether the agent is asking if the folder it was started in can be trusted, as
     * "claude remote-control" does the first time: "Trust /path/to/folder? [y/N]".
     * Only a question about exactly this folder counts.
     */
    static boolean asksToTrust(String screen, String folder) {
        return screen.contains("Trust " + folder + "? [y/N]");
    }

    /**
     * Whether the agent is asking the same about the folder it runs in, with a menu on
     * which "yes" is selected, as Antigravity CLI does the first time:
     *
     * <pre>
     * Do you trust the contents of this project?
     * > Yes, I trust this folder
     *   No, exit
     * </pre>
     *
     * The question does not name the folder; it is the one the agent was started in.
     */
    static boolean asksToTrustWithMenu(String screen) {
        return screen.contains("Do you trust the contents of this project?")
            && screen.contains("> Yes, I trust this folder");
    }

    /**
     * The address the agent has printed for reaching its sessions on this phone from
     * elsewhere, or null if it has printed none. The last one counts.
     */
    static String remoteLink(String screen, Pattern link) {
        String found = null;
        Matcher matcher = link.matcher(screen);
        while (matcher.find()) found = matcher.group();
        return found;
    }

    /** The manual pairing code printed for request {@code seq}, or null if none yet. */
    static String pairingCode(String screen, int seq) {
        if (seq <= 0) return null;
        String found = null;
        Matcher matcher = Pattern.compile("Pairing code \\(#" + seq + "\\): (\\S+)").matcher(screen);
        while (matcher.find()) found = matcher.group(1);
        return found;
    }

    /** The pairing error printed for request {@code seq}, or null if none. */
    static String pairingError(String screen, int seq) {
        if (seq <= 0) return null;
        String found = null;
        Matcher matcher = Pattern.compile("Pairing error \\(#" + seq + "\\): (.+)").matcher(screen);
        while (matcher.find()) found = matcher.group(1).trim();
        return found;
    }

    /**
     * The last lines on the terminal that say something: lines with a letter or a digit
     * in them. An agent that draws its own screen fills it with rules and frames.
     */
    static String lastLines(String screen, int count) {
        List<String> lines = new ArrayList<>();
        for (String line : screen.split("\n")) {
            line = line.trim();
            if (SAYS_SOMETHING.matcher(line).find() && !isRule(line)) lines.add(line);
        }
        StringBuilder last = new StringBuilder();
        for (String line : lines.subList(Math.max(0, lines.size() - count), lines.size())) {
            if (last.length() > 0) last.append('\n');
            last.append(line);
        }
        return last.toString();
    }

    /** Whether a line is mostly one character repeated, whatever the character: a rule or a frame's edge. */
    private static boolean isRule(String line) {
        if (line.length() < 8) return false;
        int[] counts = new int[1 << 16];
        int most = 0, total = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == ' ') continue;
            total++;
            most = Math.max(most, ++counts[c]);
        }
        return most * 2 > total;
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
