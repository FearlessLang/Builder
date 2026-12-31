// from Builder/src: java -ea --module-path ../../Commons/Commons.jar --add-modules Commons scripts/TestEclipsePlugin.java
package scripts;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import tools.Fs;
import tools.JavaTool;
import utils.Join;
import utils.Push;

/// Runs the tests of the plugin that shows the fearless projects in Eclipse.
public final class TestEclipsePlugin{
  public static void main(String[] args) throws InterruptedException{
    assert args.length == 0;
    assert Path.of("").toAbsolutePath().endsWith(Path.of("Builder", "src"));
    var classes= DeployManager.out.resolve("_plugin_test_classes");
    var mods= DeployManager.out.resolve("_plugin_test_mods");
    Fs.cleanDir(classes);
    Fs.cleanDir(mods);
    Fs.copyTreeFlat(DeployManager.repositories.resolve("Coordinator").resolve("testJars"), mods);
    Fs.copyTreeFlat(DeployManager.eclipseJars, mods);
    Fs.ofV(() -> java.nio.file.Files.copy(DeployManager.repositories.resolve("Commons").resolve("Commons.jar"), mods.resolve("Commons.jar")));
    DeployManager.pluginClasses(classes);
    Fs.runTool("javac", Push.<String>of(List.of("-encoding", "UTF-8", "-d", classes.toString(), "-cp", Join.of(Push.<String>of(DeployManager.jars(mods), classes.toString()), "", File.pathSeparator, "")), DeployManager.sources(DeployManager.plugin.resolve("test"))));
    JavaTool.runMain(List.of(), classes, mods, "org.junit.platform.console.ConsoleLauncher", "execute", "--scan-class-path", classes.toString(), "--details=summary", "--disable-ansi-colors", "--fail-if-no-tests");
    Fs.rmTree(classes);
    Fs.rmTree(mods);
  }
}
