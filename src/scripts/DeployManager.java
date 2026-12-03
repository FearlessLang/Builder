// from Builder/src: java -ea --module-path ../../Commons/Commons.jar --add-modules Commons scripts/DeployManager.java
package scripts;

import java.io.IOException;
import java.lang.module.ModuleDescriptor.Requires;
import java.lang.module.ModuleFinder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import tools.ChildJvm;
import tools.Fs;
import tools.JavacTool;
import offensiveUtils.Require;
import utils.Join;
import utils.OneOr;
import utils.Push;
import utils.Range;

/// Builds the folder out/deploy/fearless of the folder that holds the repositories, and out/deploy/fearless.zip with that folder:
/// fearless/programs holds the programs fearlessManager, fearlessOnClick and fearlessMessage, and fearless/fearless_projects/manager_gui holds the gui.
/// The repositories Commons, Frontend, Coordinator, StandardLibrary, Manager, ManagerGui and Builder are in one folder; cargo is on the PATH.
public final class DeployManager{
  static final Path repositories= Path.of("").toAbsolutePath().getParent().getParent();
  static final Path out= repositories.resolve("out").resolve("deploy");
  static final Path mods= out.resolve("_mods");
  static final Path root= out.resolve("fearless");
  static final String exe= Fs.isWindows() ? ".exe" : "";
  static final Pattern platformJar= Pattern.compile("-(windows|macos|linux)-(x64|arm64)-");
  public static void main(String[] args) throws IOException, InterruptedException{
    assert args.length == 0;
    assert Path.of("").toAbsolutePath().endsWith(Path.of("Builder", "src"));
    Fs.cleanDir(out);
    modules();
    var programs= root.resolve("programs"+(Fs.isMac() ? ".app" : ""));
    Fs.ensureDir(root);
    Fs.move(image(), programs);
    var launcher= OneOr.of("Expected one fearlessManager"+exe+" in "+programs, Fs.walk(programs, s -> s.filter(p -> p.getFileName().toString().equals("fearlessManager"+exe)).toList()).stream());
    run(repositories.resolve("Manager").resolve("fearless_message"), "cargo", "build", "--release");
    Files.copy(repositories.resolve("Manager").resolve("fearless_message").resolve("target").resolve("release").resolve("fearlessMessage"+exe), launcher.resolveSibling("fearlessMessage"+exe));
    var app= OneOr.of("Expected one folder mods in "+programs, Fs.walk(programs, s -> s.filter(p -> Files.isDirectory(p) && p.getFileName().toString().equals(JavacTool.deployedModsDirName)).toList()).stream()).getParent();
    run(out, Path.of(System.getProperty("java.home"), "bin", "java"+exe).toString(), "-ea", "-Xss16m", "--enable-native-access=Commons,Coordinator",
      "-D"+JavacTool.appDirKey+"="+app, "-D"+JavacTool.launcherKey+"="+JavacTool.consoleKey, "-p", app.resolve(JavacTool.deployedModsDirName).toString(), "-m", "FearlessManager/manager.BaseCacheMain");
    copiedLinks(programs);
    //On macOS the Java runtime gives the open event of the desk to a program only when the Info.plist of the bundle of that program has the key CFBundleDocumentTypes: an empty list claims no file.
    if (Fs.isMac()){
      run(out, "plutil", "-insert", "CFBundleDocumentTypes", "-array", programs.resolve("Contents").resolve("Info.plist").toString());
      run(out, "codesign", "--force", "--deep", "--sign", "-", programs.toString());
    }
    var gui= root.resolve("fearless_projects").resolve("manager_gui");
    Fs.copyFresh(repositories.resolve("ManagerGui").resolve("manager_gui"), gui);
    Fs.rmTree(gui.resolve(".fearless_out"));
    Fs.rmTree(gui.resolve(".out"));
    zip(out.resolve("fearless.zip"));
    Fs.rmTree(mods);
    System.out.println("Deployed to "+root);
  }
  static void run(Path folder, String... command) throws IOException, InterruptedException{
    var code= Fs.processBuilder(List.of(command)).directory(folder.toFile()).inheritIO().start().waitFor();
    Require.check(code == 0, "The command "+List.of(command)+" ended with the exit code "+code);
  }
  static void modules(){
    Fs.ensureDir(mods);
    Fs.copyTreeFlat(repositories.resolve("Coordinator").resolve("externalJars"), mods);
    var current= (Fs.isWindows() ? "windows" : Fs.isMac() ? "macos" : "linux")+"-"+(System.getProperty("os.arch").contains("aarch64") ? "arm64" : "x64");
    Fs.walk(mods, s -> s.filter(p -> !p.toString().endsWith(".jar") || platformJar.matcher(p.getFileName().toString()).find() && !p.getFileName().toString().contains("-"+current+"-")).filter(Files::isRegularFile).toList()).forEach(Fs::rmTree);
    module("Commons", repositories.resolve("Commons").resolve("src"));
    module("FearlessFrontend", repositories.resolve("Frontend").resolve("FearlessFrontend").resolve("src"), repositories.resolve("Frontend").resolve("FearlessFrontend").resolve("srcModule"));
    module("Coordinator", repositories.resolve("Coordinator").resolve("src"), repositories.resolve("Coordinator").resolve("srcModule"));
    module("FearlessOnClick", repositories.resolve("Manager").resolve("fearless_on_click").resolve("src"), repositories.resolve("Manager").resolve("fearless_on_click").resolve("src_module"));
    module("FearlessManager", repositories.resolve("Manager").resolve("fearless_manager").resolve("src"), repositories.resolve("Manager").resolve("fearless_manager").resolve("src_module"));
  }
  static void module(String name, Path... srcs){
    var classes= out.resolve("_classes").resolve(name);
    JavacTool.javac(List.of(srcs), classes, mods);
    JavacTool.jar(classes, mods.resolve(name+".jar"));
    Fs.rmTree(out.resolve("_classes"));
  }
  /// The modules of the JDK that the modules of mods need: the jars of mods stay jars in the image, since the Coordinator compiles against those jars.
  static Path runtime(){
    var all= ModuleFinder.of(mods).findAll();
    var ours= all.stream().map(m -> m.descriptor().name()).collect(Collectors.toUnmodifiableSet());
    var needed= all.stream().flatMap(m -> m.descriptor().requires().stream()).filter(r -> !r.modifiers().contains(Requires.Modifier.STATIC)).map(Requires::name).filter(n -> !ours.contains(n)).distinct().sorted();
    var res= out.resolve("_runtime");
    Fs.runTool("jlink", List.of("--module-path", Path.of(System.getProperty("java.home"), "jmods").toString(), "--add-modules", Join.of(needed, "", ",", ""),
      "--output", res.toString(), "--no-header-files", "--no-man-pages", "--strip-debug", "--compress", "zip-0"));
    return res;
  }
  static String options(String nativeAccess){
    return Join.of(Push.<String>of(List.of("-ea", "-Xss16m", "--enable-native-access="+nativeAccess, "-D"+JavacTool.appDirKey+"=$APPDIR", "-D"+JavacTool.launcherKey+"="+JavacTool.consoleKey), ChildJvm.rootLocale), "", " ", "");
  }
  /// One image with the launchers fearlessManager and fearlessOnClick; neither opens a console.
  /// The folder app of content becomes part of the folder app of the image.
  static Path image(){
    var packaging= repositories.resolve("Coordinator").resolve("_fearless_packaging");
    var icon= Fs.isWindows() ? packaging.resolve("windows").resolve("icon.ico") : Fs.isMac() ? packaging.resolve("macos").resolve("icon.icns") : packaging.resolve("linux").resolve("icon.png");
    var content= out.resolve("_content").resolve("app");
    Fs.copyFresh(repositories.resolve("StandardLibrary").resolve("base"), content.resolve("stdLib").resolve("base"));
    Fs.copyFresh(repositories.resolve("StandardLibrary").resolve("rt"), content.resolve("stdLib").resolve("rt"));
    Fs.copyFresh(repositories.resolve("StandardLibrary").resolve("fonts"), content.resolve("stdLib").resolve("fonts"));
    var onClick= out.resolve("_content").resolve("fearlessOnClick.properties");
    Fs.writeUtf8(onClick, "module=FearlessOnClick/onClick.Main\njava-options="+options("Commons,FearlessOnClick")+"\nicon="+icon.toString().replace("\\", "\\\\")+"\n");
    var runtime= runtime();
    Fs.runTool("jpackage", List.of("--type", "app-image", "--dest", out.toString(), "--name", "fearlessManager", "--icon", icon.toString(),
      "--module-path", mods.toString(), "--module", "FearlessManager/manager.Main", "--runtime-image", runtime.toString(),
      "--java-options", options("Commons,Coordinator,FearlessManager"), "--add-launcher", "fearlessOnClick="+onClick, "--app-content", content.toString()));
    Fs.rmTree(runtime);
    Fs.rmTree(out.resolve("_content"));
    return out.resolve("fearlessManager"+(Fs.isMac() ? ".app" : ""));
  }
  /// The zip holds no link: each link of the image becomes a copy of the file that the link names, before the image is signed.
  static void copiedLinks(Path programs) throws IOException{
    for (var link : Fs.walk(programs, s -> s.filter(Files::isSymbolicLink).toList())){
      var bytes= Files.readAllBytes(link);
      Files.delete(link);
      Files.write(link, bytes);
    }
  }
  /// The zip file system of the JDK writes the permissions of an entry without the bit "regular file", and the unzip of macOS drops the permissions of such an entry.
  static void markRegularFiles(Path zip) throws IOException{
    var b= ByteBuffer.wrap(Files.readAllBytes(zip)).order(ByteOrder.LITTLE_ENDIAN);
    var end= b.capacity() - 22;
    assert b.getInt(end) == 0x06054b50;
    var at= b.getInt(end + 16);
    for (var _ : Range.of(0, Short.toUnsignedInt(b.getShort(end + 10)))){
      assert b.getInt(at) == 0x02014b50;
      if (b.getInt(at + 38) != 0){ b.putInt(at + 38, b.getInt(at + 38) | 0100000 << 16); }
      at += 46 + Short.toUnsignedInt(b.getShort(at + 28)) + Short.toUnsignedInt(b.getShort(at + 30)) + Short.toUnsignedInt(b.getShort(at + 32));
    }
    Files.write(zip, b.array());
  }
  /// A zip stores the time of an entry with no time zone, and the program that extracts the zip reads that time in the time zone of its own desk.
  /// The time zones of the world span 26 hours: an entry with the time of its file less 26 hours is extracted with a time in the past on every desk, and a fearless project with a time in the future does not compile.
  static FileTime past(Path p) throws IOException{ return FileTime.from(Files.getLastModifiedTime(p).toInstant().minus(Duration.ofHours(26))); }
  /// The zip keeps the permissions of the files on the desks that have them: a program stays a program.
  static void zip(Path zip) throws IOException{
    try (var fs= FileSystems.newFileSystem(zip, Map.of("create", "true", "enablePosixFileAttributes", "true"))){
      for (var p : Fs.walk(root, Stream::toList)){
        var to= fs.getPath("/fearless").resolve(root.relativize(p).toString().replace(root.getFileSystem().getSeparator(), "/"));
        if (Files.isDirectory(p)){ Files.setLastModifiedTime(Files.createDirectories(to), past(p)); continue; }
        Files.copy(p, to);
        Files.setLastModifiedTime(to, past(p));
        if (!Fs.isWindows()){ Files.setPosixFilePermissions(to, Files.getPosixFilePermissions(p)); }
      }
    }
    markRegularFiles(zip);
  }
}
