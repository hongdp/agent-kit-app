#!/usr/bin/env python3
"""Wire the bootstrap patch into app/build.gradle and the embedded-zip assembly file."""
import pathlib, sys
root = pathlib.Path(sys.argv[1])
g = root / "app/build.gradle"; s = g.read_text()
marker = "variant.javaCompileProvider.get().dependsOn(downloadBootstraps)"
assert marker in s and "patchBootstraps" not in s
task = '''
// tagkit: byte-patch the verified upstream bootstraps for this app's package id.
task patchBootstraps() {
    dependsOn downloadBootstraps
    doLast {
        ["aarch64", "arm", "i686", "x86_64"].each { arch ->
            def src = new File(projectDir, "src/main/cpp/bootstrap-" + arch + ".zip")
            def dst = new File(projectDir, "src/main/cpp/tagkit-bootstrap-" + arch + ".zip")
            def inputs = [src, new File(rootDir, "fork/patch-bootstrap.sh"), new File(rootDir, "fork/assets/tagkit/repoint-deb.sh")]
            if (!dst.exists() || inputs.any { dst.lastModified() < it.lastModified() }) {
                def p = ["bash", new File(rootDir, "fork/patch-bootstrap.sh").path, src.path, dst.path].execute()
                p.waitForProcessOutput(System.out, System.err)
                if (p.exitValue() != 0) throw new GradleException("patch-bootstrap.sh failed for " + arch)
                // The zips are pulled into the native library by an .incbin, which the
                // native build does not track; touching the file that includes them
                // makes it rebuild.
                new File(projectDir, "src/main/cpp/termux-bootstrap-zip.S").setLastModified(System.currentTimeMillis())
            }
        }
    }
}
'''
i = s.index("afterEvaluate")
s = s[:i] + task.lstrip("\n") + "\n" + s[i:]
s = s.replace(marker, "variant.javaCompileProvider.get().dependsOn(patchBootstraps)")
# the native library embeds the patched zips, so its build must come after the patch
hook = """        variant.javaCompileProvider.get().dependsOn(patchBootstraps)
    }
"""
assert s.count(hook) == 1
s = s.replace(hook, hook + """    // tagkit: the native library embeds the patched zips
    tasks.matching { it.name.startsWith("buildNdkBuild") }.configureEach { dependsOn patchBootstraps }
""")
g.write_text(s)
z = root / "app/src/main/cpp/termux-bootstrap-zip.S"; t = z.read_text()
for a in ("i686", "x86_64", "aarch64", "arm"):
    t = t.replace('"bootstrap-%s.zip"' % a, '"tagkit-bootstrap-%s.zip"' % a)
z.write_text(t)
for f in ("app/src/main/res/values/strings.xml", "termux-shared/src/main/res/values/strings.xml"):
    p = root / f; x = p.read_text()
    x = x.replace('<!ENTITY TERMUX_APP_NAME "Termux">', '<!ENTITY TERMUX_APP_NAME "Agent Kit">')
    p.write_text(x)
print("wired")
