package com.tagkit.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads what an agent's sign-in command has printed on its terminal. */
final class SignInOutput {

    private SignInOutput() {}

    /**
     * The address of the sign-in page: the last one printed, since a command that is asked
     * again prints a new one and the old one stops working.
     *
     * @return the address, or null if none has been printed yet
     */
    static String findPage(String screen, Pattern page) {
        String found = null;
        Matcher matcher = page.matcher(screen);
        while (matcher.find()) found = matcher.group();
        return found;
    }

    /**
     * The last lines the command printed, without the sign-in address, which is long and
     * which the screen offers as a button anyway. This is where the command says what it
     * is waiting for and what was wrong with a code.
     */
    static String lastLines(String screen, Pattern page, int count) {
        List<String> lines = new ArrayList<>();
        for (String line : screen.split("\n")) {
            line = line.trim();
            if (!line.isEmpty() && !page.matcher(line).find()) lines.add(line);
        }
        StringBuilder last = new StringBuilder();
        for (String line : lines.subList(Math.max(0, lines.size() - count), lines.size())) {
            if (last.length() > 0) last.append('\n');
            last.append(line);
        }
        return last.toString();
    }

}
