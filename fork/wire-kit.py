#!/usr/bin/env python3
"""Wire the Agent Kit screens into the Termux app: the two edits to upstream files that
the setup screen (app/src/main/java/com/tagkit/kit) needs. Run once, after rename.sh and
wire-build.py; everything else it needs is in files that upstream does not have.

  1. AndroidManifest.xml: the setup screen becomes the launcher activity in place of the
     terminal, and its service is declared.
  2. app/build.gradle: the scripts in fork/assets are packaged as assets. They stay under
     fork/ because rename.sh must never touch them (one of them runs in Termux).
"""
import pathlib, sys
root = pathlib.Path(sys.argv[1])

m = root / "app/src/main/AndroidManifest.xml"; s = m.read_text()
assert "kit.KitActivity" not in s
launcher = '''            <intent-filter>
                <action android:name="android.intent.action.MAIN" />

                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />

                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>

            <meta-data
                android:name="android.app.shortcuts"
                android:resource="@xml/shortcuts" />
'''
terminal = '''        <activity
            android:name=".app.TermuxActivity"
'''
assert s.count(launcher) == 1 and s.count(terminal) == 1
s = s.replace(launcher, "")
kit = '''        <!-- tagkit: the setup screen is what the launcher opens; the terminal is reached from it. -->
        <activity
            android:name=".kit.KitActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|smallestScreenSize|density|screenLayout|keyboard|keyboardHidden|navigation"
            android:label="@string/application_name"
            android:resizeableActivity="true"
            android:theme="@style/Theme.Kit"
            android:windowSoftInputMode="adjustResize"
            tools:targetApi="n">
''' + launcher + '''        </activity>

        <service
            android:name=".kit.SetupService"
            android:exported="false" />

        <service
            android:name=".kit.PairingService"
            android:exported="false" />

        <service
            android:name=".kit.AgentService"
            android:exported="false" />

        <receiver
            android:name=".kit.ApiReceiver"
            android:exported="false" />

        <receiver
            android:name=".kit.BootReceiver"
            android:exported="false">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
            </intent-filter>
        </receiver>

'''
s = s.replace(terminal, kit + terminal)
m.write_text(s)

g = root / "app/build.gradle"; s = g.read_text()
anchor = '''    externalNativeBuild {
        ndkBuild {
            path "src/main/cpp/Android.mk"
        }
    }
'''
assert s.count(anchor) == 1 and "fork/assets" not in s
s = s.replace(anchor, anchor + '''
    // tagkit: the scripts the setup screen runs
    sourceSets.main.assets.srcDirs += new File(rootDir, "fork/assets")
''')
g.write_text(s)
print("wired")
