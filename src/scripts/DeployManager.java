// from Builder/src: java -ea --module-path ../../Commons/Commons.jar --add-modules Commons scripts/DeployManager.java
package scripts;

import java.io.File;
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
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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

/// Builds the folder out/deploy/fearless(versionId) of the folder that holds the repositories, and out/deploy/fearless(versionId).zip with that folder, or out/deploy/fearless(versionId).pkg on macOS:
/// its folder programs, or its app Fearless on macOS, holds the programs fearlessManager and fearlessMessage, and its folder fearless_projects/manager_gui holds the gui.
/// Its folder eclipse_plugin holds the plugin that shows the fearless projects in Eclipse.
/// The manager folder is inside that folder too: two versions of Fearless never read the data of each other.
/// The repositories Commons, Frontend, Coordinator, StandardLibrary, Manager, ManagerGui and Builder are in one folder; cargo is on the PATH.
public final class DeployManager{
  static final Path repositories= Path.of("").toAbsolutePath().getParent().getParent();
  static final Path out= repositories.resolve("out").resolve("deploy");
  static final Path mods= out.resolve("_mods");
  static final String name= "fearless"+versionId();
  static final Path root= out.resolve(name);
  static final String exe= Fs.isWindows() ? ".exe" : "";
  static final Pattern platformJar= Pattern.compile("-(windows|macos|linux)-(x64|arm64)-");
  public static void main(String[] args) throws IOException, InterruptedException{
    assert args.length == 0;
    assert Path.of("").toAbsolutePath().endsWith(Path.of("Builder", "src"));
    Fs.cleanDir(out);
    modules();
    var programs= root.resolve(Fs.isMac() ? "Fearless.app" : "programs");
    Fs.ensureDir(root);
    Fs.move(image(), programs);
    var launcher= OneOr.of("Expected one fearlessManager"+exe+" in "+programs, Fs.walk(programs, s -> s.filter(p -> p.getFileName().toString().equals("fearlessManager"+exe)).toList()).stream());
    run(repositories.resolve("Manager").resolve("fearless_message"), "cargo", "build", "--release");
    Files.copy(repositories.resolve("Manager").resolve("fearless_message").resolve("target").resolve("release").resolve("fearlessMessage"+exe), launcher.resolveSibling("fearlessMessage"+exe));
    var app= OneOr.of("Expected one folder mods in "+programs, Fs.walk(programs, s -> s.filter(p -> Files.isDirectory(p) && p.getFileName().toString().equals(JavacTool.deployedModsDirName)).toList()).stream()).getParent();
    run(out, Path.of(System.getProperty("java.home"), "bin", "java"+exe).toString(), "-ea", "-Xss16m", "--enable-native-access=Commons,Coordinator",
      "-D"+JavacTool.appDirKey+"="+app, "-p", app.resolve(JavacTool.deployedModsDirName).toString(), "-m", "FearlessManager/manager.BaseCacheMain");
    copiedLinks(programs);
    if (Fs.isMac()){
      var info= programs.resolve("Contents").resolve("Info.plist").toString();
      run(out, "plutil", "-insert", "LSUIElement", "-bool", "true", info);
      run(out, "plutil", "-replace", "CFBundleName", "-string", "Fearless", info);
      run(out, "codesign", "--force", "--deep", "--sign", "-", programs.toString());
    }
    var gui= root.resolve("fearless_projects").resolve("manager_gui");
    Fs.copyFresh(repositories.resolve("ManagerGui").resolve("manager_gui"), gui);
    Fs.rmTree(gui.resolve(".fearless_out"));
    Fs.rmTree(gui.resolve(".out"));
    eclipsePlugin(launcher.resolveSibling("fearlessMessage"+exe), app.resolve("stdLib").resolve("baseCache"));
    if (Fs.isMac()){ pkg(); }
    else{ zip(out.resolve(name+".zip")); }
    Fs.rmTree(mods);
    System.out.println("Deployed to "+root);
  }
  static List<String> jars(Path folder){ return Fs.walk(folder, s -> s.filter(p -> p.toString().endsWith(".jar")).map(Path::toString).toList()); }
  static List<String> sources(Path folder){ return Fs.walk(folder, s -> s.filter(p -> p.toString().endsWith(".java")).map(Path::toString).toList()); }
  static final Path plugin= repositories.resolve("ManagerGui").resolve("eclipse_plugin");
  static final Path eclipseJars= repositories.resolve("ManagerGui").resolve("eclipse_jars");
  /// The java that runs Eclipse is older than the java of everything else here.
  static void pluginClasses(Path classes){
    Fs.runTool("javac", Push.<String>of(List.of("-encoding", "UTF-8", "--release", "21", "-Xlint:-path", "-d", classes.toString(), "-cp", Join.of(jars(eclipseJars), "", File.pathSeparator, "")), sources(plugin.resolve("src"))));
  }
  /// Eclipse loads the plugin again only when the version of the plugin changes: each deploy gives a version of its own.
  static void eclipsePlugin(Path message, Path baseCache){
    var folder= root.resolve("eclipse_plugin");
    var classes= out.resolve("_plugin_classes");
    var manifest= out.resolve("_manifest.mf");
    var version= "3.8.0."+DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC).format(Instant.now());
    pluginClasses(classes);
    Fs.writeUtf8(manifest, Fs.readUtf8(plugin.resolve("META-INF").resolve("MANIFEST.MF")).replace("Bundle-Version: 3.8.0\n", "Bundle-Version: "+version+"\n"));
    assert Fs.readUtf8(manifest).contains(version);
    Fs.ensureDir(folder.resolve("plugins"));
    var content= Stream.of("plugin.xml", "icons", "syntaxes", "themes").flatMap(n -> Stream.of("-C", plugin.toString(), n)).toList();
    Fs.runTool("jar", Push.<String>of(List.of("--create", "--file", folder.resolve("plugins").resolve("fearlessPluginProject_"+version+".jar").toString(), "--manifest", manifest.toString(), "-C", classes.toString(), "."), content));
    Fs.writeUtf8(folder.resolve("manager.info"), "{\"fearlessMessage\":\""+from(folder, message)+"\",\"baseCache\":\""+from(folder, baseCache)+"\"}\n");
    Fs.rmTree(classes);
    Fs.rmTree(manifest);
  }
  static String from(Path folder, Path to){ return folder.relativize(to).toString().replace("\\", "/"); }
  static String versionId(){
    var id= Fs.readUtf8(repositories.resolve("Builder").resolve("release.txt")).lines().findFirst().get();
    assert id.matches("[0-9_]+");
    return id;
  }
  static void run(Path folder, String... command) throws IOException, InterruptedException{
    var code= Fs.processBuilder(List.of(command)).directory(folder.toFile()).inheritIO().start().waitFor();
    Require.check(code == 0, "The command "+List.of(command)+" ended with the exit code "+code);
  }
  static String current(){ return (Fs.isWindows() ? "windows" : Fs.isMac() ? "macos" : "linux")+"-"+(System.getProperty("os.arch").contains("aarch64") ? "arm64" : "x64"); }
  static void modules(){
    Fs.ensureDir(mods);
    Fs.copyTreeFlat(repositories.resolve("Coordinator").resolve("externalJars"), mods);
    Fs.walk(mods, s -> s.filter(p -> !p.toString().endsWith(".jar") || platformJar.matcher(p.getFileName().toString()).find() && !p.getFileName().toString().contains("-"+current()+"-")).filter(Files::isRegularFile).toList()).forEach(Fs::rmTree);
    module("Commons", repositories.resolve("Commons").resolve("src"));
    module("FearlessFrontend", repositories.resolve("Frontend").resolve("FearlessFrontend").resolve("src"), repositories.resolve("Frontend").resolve("FearlessFrontend").resolve("srcModule"));
    module("Coordinator", repositories.resolve("Coordinator").resolve("src"), repositories.resolve("Coordinator").resolve("srcModule"));
    Fs.copyTreeFlat(repositories.resolve("Manager").resolve("external_jars"), mods);
    module("FearlessManager", repositories.resolve("Manager").resolve("fearless_manager").resolve("src"), repositories.resolve("Manager").resolve("fearless_manager").resolve("src_module"));
  }
  static void module(String name, Path... srcs){
    var classes= out.resolve("_classes").resolve(name);
    JavacTool.javac(List.of(srcs), classes, mods, List.of("-classfile"));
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
  static String options(){
    return Join.of(Push.<String>of(List.of("-ea", "-Xss16m", "--enable-native-access=Commons,Coordinator,FearlessManager,fileassociations,io.github.humbleui.skija.shared", "--add-modules=io.github.humbleui.skija."+current().replace('-', '.'), "-D"+JavacTool.appDirKey+"=$APPDIR"), ChildJvm.rootLocale), "", " ", "");
  }
  /// The image of the program fearlessManager, which opens no console.
  /// The folder app of content becomes part of the folder app of the image.
  static Path image(){
    var packaging= repositories.resolve("Coordinator").resolve("_fearless_packaging");
    var icon= Fs.isWindows() ? packaging.resolve("windows").resolve("icon.ico") : Fs.isMac() ? packaging.resolve("macos").resolve("icon.icns") : packaging.resolve("linux").resolve("icon.png");
    var content= out.resolve("_content").resolve("app");
    Fs.copyFresh(repositories.resolve("StandardLibrary").resolve("base"), content.resolve("stdLib").resolve("base"));
    Fs.copyFresh(repositories.resolve("StandardLibrary").resolve("rt"), content.resolve("stdLib").resolve("rt"));
    Fs.copyFresh(repositories.resolve("StandardLibrary").resolve("fonts"), content.resolve("stdLib").resolve("fonts"));
    var runtime= runtime();
    Fs.runTool("jpackage", List.of("--type", "app-image", "--dest", out.toString(), "--name", "fearlessManager", "--icon", icon.toString(),
      "--module-path", mods.toString(), "--module", "FearlessManager/manager.Main", "--runtime-image", runtime.toString(),
      "--java-options", options(), "--app-content", content.toString()));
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
        var to= fs.getPath("/"+name).resolve(root.relativize(p).toString().replace(root.getFileSystem().getSeparator(), "/"));
        if (Files.isDirectory(p)){ Files.setLastModifiedTime(Files.createDirectories(to), past(p)); continue; }
        Files.copy(p, to);
        Files.setLastModifiedTime(to, past(p));
        if (!Fs.isWindows()){ Files.setPosixFilePermissions(to, Files.getPosixFilePermissions(p)); }
      }
    }
    markRegularFiles(zip);
  }
  /// macOS runs a program of a downloaded zip from a hidden folder, without the folders next to that program. The files that a package installs run from their own folder.
  /// The package installs the folder fearless(versionId) in the home folder of the person: that folder is where fearlessManager creates the manager folder.
  static void pkg() throws IOException, InterruptedException{
    run(root, "chmod", "-R", "u+w", ".");
    var work= out.resolve("_pkg");
    Fs.ensureDir(work);
    var components= work.resolve("components.plist");
    run(work, "pkgbuild", "--analyze", "--root", root.toString(), components.toString());
    Fs.writeUtf8(components, Fs.readUtf8(components).replaceAll("(<key>BundleIsRelocatable</key>\\s*)<true/>", "$1<false/>"));
    run(work, "pkgbuild", "--root", root.toString(), "--component-plist", components.toString(), "--identifier", name, "--version", "1", "--install-location", "/"+name, "content.pkg");
    var architecture= System.getProperty("os.arch").contains("aarch64") ? "arm64" : "x86_64";
    Fs.writeUtf8(work.resolve("conclusion.txt"), """
Fearless is in the folder %s of your home folder.
To see that folder: in the Finder, open the menu Go, then Home.
Start Fearless in that folder.
""".formatted(name));
    Fs.writeUtf8(work.resolve("distribution.xml"), """
<?xml version="1.0" encoding="utf-8"?>
<installer-gui-script minSpecVersion="1">
  <title>Fearless</title>
  <conclusion file="conclusion.txt" mime-type="text/plain"/>
  <options customize="never" require-scripts="false" hostArchitectures="%1$s"/>
  <domains enable_anywhere="false" enable_currentUserHome="true" enable_localSystem="false"/>
  <choices-outline><line choice="content"/></choices-outline>
  <choice id="content"><pkg-ref id="%2$s"/></choice>
  <pkg-ref id="%2$s" version="1">content.pkg</pkg-ref>
</installer-gui-script>
""".formatted(architecture, name));
    run(work, "productbuild", "--distribution", "distribution.xml", "--package-path", ".", "--resources", ".", out.resolve(name+".pkg").toString());
    Fs.rmTree(work);
  }
}
