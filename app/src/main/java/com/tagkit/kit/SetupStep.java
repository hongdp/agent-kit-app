package com.tagkit.kit;

import androidx.annotation.StringRes;

import com.tagkit.R;

/** A step of the setup: its title on screen and the script that carries it out. */
enum SetupStep {

    /** Import only: done by {@link ImportReceiver}, not by a script. */
    RECEIVE(R.string.kit_step_receive),
    BASE(R.string.kit_step_base, "setup.sh", "base"),
    TOOLS(R.string.kit_step_tools, "setup.sh", "tools"),
    CLAUDE(R.string.kit_step_claude, "setup.sh", "claude"),
    AGY(R.string.kit_step_agy, "setup.sh", "agy"),
    CODEX(R.string.kit_step_codex, "setup.sh", "codex"),
    /** Import only: makes the received data work in this app. */
    IMPORT(R.string.kit_step_import, "import.sh", "--finish");

    @StringRes final int title;
    /** The script in fork/assets/tagkit and its arguments; empty for a step without one. */
    final String[] command;

    SetupStep(@StringRes int title, String... command) {
        this.title = title;
        this.command = command;
    }

}
