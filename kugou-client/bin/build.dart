import 'dart:convert';
import 'dart:io';

Future<void> dart(List<String> args) async {
  final process = await Process.start(
    Platform.resolvedExecutable,
    args,
    mode: ProcessStartMode.inheritStdio,
  );
  final code = await process.exitCode;
  if (code != 0) exit(code);
}

void main(List<String> args) async {
  final output = Directory(args.first).absolute;
  await dart([
    'pub',
    'get',
    '--enforce-lockfile',
    if (args.contains('--offline')) '--offline',
  ]);
  final build = Directory('.dart_tool/musik')..createSync(recursive: true);
  final js = File.fromUri(build.uri.resolve('client.js'));
  await dart([
    'compile',
    'js',
    '-O2',
    '--no-source-maps',
    '-o',
    js.path,
    'bin/client.dart',
  ]);
  final assets = Directory.fromUri(output.uri.resolve('kugou/'))
    ..createSync(recursive: true);
  js.copySync(File.fromUri(assets.uri.resolve('client.js')).path);

  final config = File('.dart_tool/package_config.json').absolute;
  final packages = jsonDecode(config.readAsStringSync())['packages'] as List;
  final sdk = File(Platform.resolvedExecutable).parent.parent;
  final notices = StringBuffer('Dart SDK\n')
    ..writeln(File.fromUri(sdk.uri.resolve('LICENSE')).readAsStringSync());
  for (final package in packages) {
    if (package['name'] == 'musik_kugou_client') continue;
    final root = config.uri.resolve(package['rootUri'] as String);
    final folder = Directory.fromUri(root);
    for (final file in folder.listSync().whereType<File>()) {
      if (RegExp(
        r'^licen[cs]e(?:\..*)?$',
        caseSensitive: false,
      ).hasMatch(file.uri.pathSegments.last)) {
        notices
          ..writeln('\n${package['name']}')
          ..writeln(file.readAsStringSync());
      }
    }
  }
  File.fromUri(
    assets.uri.resolve('licenses.txt'),
  ).writeAsStringSync(notices.toString());
}
