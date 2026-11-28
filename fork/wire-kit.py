#!/usr/bin/env python3
"""Wire the Agent Kit screens into the Termux app: the two edits to upstream files that
the setup screen (app/src/main/java/com/tagkit/kit) needs. Run once, after rename.sh and
wire-build.py; everything else it needs is in files that upstream does not have.

  1. AndroidManifest.xml: the setup screen becomes the launcher activity in place of the
     terminal, and its service is declared.
  2. app/build.gradle: the scripts in fork/assets are packaged as assets. They stay under
     fork/ because rename.sh must never touch them (one of them runs in Termux).
  3. app/build.gradle and gradle.properties: Agent Kit's own version, and the release
     key taken from the environment.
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
# its own launcher icon, so that it is not taken for Termux
icon_old = '        android:icon="@mipmap/ic_launcher"\n        android:label="@string/application_name"\n        android:requestLegacyExternalStorage="true"\n        android:roundIcon="@mipmap/ic_launcher_round"\n'
icon_new = '        android:icon="@mipmap/ic_kit_launcher"\n        android:label="@string/application_name"\n        android:requestLegacyExternalStorage="true"\n        android:roundIcon="@mipmap/ic_kit_launcher_round"\n'
assert s.count(icon_old) == 1
s = s.replace(icon_old, icon_new)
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

# 3. app/build.gradle: Agent Kit's version behind Termux's, and the owner's release key
#    from the environment.
for old, new in (('        versionCode 118\n        versionName "0.118.0"\n', '        // tagkit: Termux\'s version stays in front, because packages read it as TERMUX_VERSION\n        // and compare it; Agent Kit\'s own version follows it. The code grows with both.\n        def kit = (project.properties.kitVersion as String).tokenize(\'.\').collect { it as int }\n        versionCode 118 * 1000000 + kit[0] * 10000 + kit[1] * 100 + kit[2]\n        versionName "0.118.0+kit." + project.properties.kitVersion\n        buildConfigField "String", "KIT_VERSION", "\\"" + project.properties.kitVersion + "\\""\n'), ("    signingConfigs {\n        debug {\n            storeFile file('testkey_untrusted.jks')\n            keyAlias 'alias'\n            storePassword 'xrj45yWGLbsO7W0v'\n            keyPassword 'xrj45yWGLbsO7W0v'\n        }\n    }\n\n    buildTypes {\n        release {\n            minifyEnabled true\n", '    signingConfigs {\n        debug {\n            storeFile file(\'testkey_untrusted.jks\')\n            keyAlias \'alias\'\n            storePassword \'xrj45yWGLbsO7W0v\'\n            keyPassword \'xrj45yWGLbsO7W0v\'\n        }\n        // tagkit: the release key is the owner\'s and is not in the repository. It comes\n        // from the environment; without it the release build is left unsigned.\n        release {\n            if (System.getenv("TAGKIT_RELEASE_STORE_FILE")) {\n                storeFile file(System.getenv("TAGKIT_RELEASE_STORE_FILE"))\n                storePassword System.getenv("TAGKIT_RELEASE_STORE_PASSWORD")\n                keyAlias System.getenv("TAGKIT_RELEASE_KEY_ALIAS")\n                keyPassword System.getenv("TAGKIT_RELEASE_KEY_PASSWORD")\n            }\n        }\n    }\n\n    buildTypes {\n        release {\n            if (System.getenv("TAGKIT_RELEASE_STORE_FILE")) signingConfig signingConfigs.release\n            minifyEnabled true\n')):
    assert s.count(old) == 1
    s = s.replace(old, new)
g.write_text(s)

p = root / "gradle.properties"; t = p.read_text()
assert "kitVersion" not in t
p.write_text(t + """
# tagkit: Agent Kit's own version, as major.minor.patch: the latest release, which is what
# a build from source then calls itself. The release workflow sets it from the tag.
kitVersion=0.1.0
""")
print("wired")
