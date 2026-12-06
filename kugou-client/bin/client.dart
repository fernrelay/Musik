import 'dart:convert';
import 'dart:js_interop';

import 'package:http/http.dart' as http;
import 'package:kugou_api/kugou_api.dart';

@JS('Musik.arguments')
external JSString _arguments();

@JS('Musik.exchange')
external JSString _exchange(JSString request);

@JS('Musik.event')
external void _event(JSString message);

void emit(String type, Map<String, dynamic> data) =>
    _event(jsonEncode({'type': type, 'data': data}).toJS);

// Android owns TLS and cancellation. This isolated page never loads remote code.
class AndroidClient extends http.BaseClient {
  @override
  Future<http.StreamedResponse> send(http.BaseRequest request) async {
    final body = await request.finalize().toBytes();
    // The package's SMS sender still advertises an HTTP origin. The same
    // provider login API is served on this certificate-valid HTTPS endpoint.
    final url = request.url;
    final target =
        url.scheme == 'http' &&
            url.host == 'login.user.kugou.com' &&
            url.path == '/v7/send_mobile_code'
        ? url.replace(scheme: 'https', host: 'login-user.kugou.com')
        : url;
    final json = _exchange(
      jsonEncode({
        'method': request.method,
        'url': target.toString(),
        'headers': request.headers,
        'body': base64Encode(body),
      }).toJS,
    ).toDart;
    final reply = jsonDecode(json) as Map;
    if (reply['code'] == null) throw http.ClientException('Transport failed');
    return http.StreamedResponse(
      Stream.value(base64Decode(reply['body'] as String)),
      reply['code'] as int,
      headers: Map<String, String>.from(reply['headers'] as Map),
      request: request,
    );
  }
}

Map<String, dynamic> session(KuGouApi api) {
  final client = api.httpClient;
  if ((client.userid ?? 0) <= 0 || (client.token ?? '').isEmpty) {
    throw StateError('missing session');
  }
  return {
    'userid': client.userid,
    'token': client.token,
    'mid': client.mid,
    'dfid': client.dfid,
  };
}

Future<Map<String, dynamic>> login(KuGouApi api) async {
  String? displayedImage;
  await for (final state in api.login.qrCodeStream(qrimg: true)) {
    switch (state) {
      case QrCodeState.waiting:
        final image = api.login.qrInfo?.qrImg;
        if (image == null || image.isEmpty) throw StateError('missing image');
        if (image != displayedImage) {
          displayedImage = image;
          emit('progress', {'state': 'waiting', 'image': image});
        }
      case QrCodeState.scanned:
        emit('progress', {'state': 'scanned'});
      case QrCodeState.confirmed:
        return session(api);
      case QrCodeState.expired:
        return {'expired': true};
      case QrCodeState.error:
        throw StateError('login failed');
    }
  }
  throw StateError('login interrupted');
}

Future<Map<String, dynamic>> run(KuGouApi api, Map args) async {
  final page = args['page'] as int? ?? 1;
  const size = 30;
  switch (args['operation']) {
    case 'login':
      return login(api);
    case 'sendSms':
      final sent = await api.login.sendCaptcha(phone: args['phone'] as String);
      final message = sent.message ?? '';
      final code =
          sent.errorCode ??
          int.tryParse(
            RegExp(
                  r'code: (20015|20016|20017)\b',
                ).firstMatch(message)?.group(1) ??
                '',
          );
      return {'sent': sent.success, 'code': code, 'mid': api.httpClient.mid};
    case 'verifySms':
      final result = await api.login.byCaptcha(
        phone: args['phone'] as String,
        captcha: args['captcha'] as String,
      );
      return result.success == true ? session(api) : {'rejected': true};
    case 'playlists':
      final response = await api.user.playlists(page: page, pageSize: size);
      final rows = response.list;
      if (rows == null && response.totalCount != 0) throw FormatException();
      return {
        'rows': [
          for (final row in rows ?? <PlaylistInfo>[])
            {
              'global_collection_id': row.globalCollectionId ?? '',
              'name': row.name ?? '',
            },
        ],
        'more': hasMore(rows?.length ?? 0, response.totalCount, page, size),
      };
    case 'tracks':
      final response = await api.playlist.tracks(
        id: args['id'] as String,
        page: page,
        pageSize: size,
      );
      final rows = response.songs;
      if (rows == null && response.songCount != 0) throw FormatException();
      return {
        'rows': [
          for (final row in rows ?? <Song>[])
            {
              'hash': row.hash ?? '',
              'filename': row.name ?? '',
              'songname': row.songName ?? '',
              'singername': row.singer ?? '',
              'album_id': row.albumId,
              'album_audio_id': row.albumAudioId,
            },
        ],
        'more': hasMore(rows?.length ?? 0, response.songCount, page, size),
      };
    case 'playback':
      final row = await api.song.url(
        hash: args['hash'] as String,
        albumId: args['albumId'] as int? ?? 0,
        albumAudioId: args['audioId'] as int? ?? 0,
      );
      return {
        'url': row.url ?? '',
        'backup': row.backupUrls ?? <String>[],
        'status': row.status,
        'privStatus': row.privStatus,
      };
    default:
      throw ArgumentError('unknown operation');
  }
}

bool hasMore(int count, int? total, int page, int size) =>
    count > 0 && (total == null ? count >= size : page * size < total);

void main() async {
  KuGouApi? api;
  try {
    final args = jsonDecode(_arguments().toDart) as Map;
    api = KuGouApi(
      retryOptions: RetryOptions(
        maxAttempts: const {'sendSms', 'verifySms'}.contains(args['operation'])
            ? 1
            : 2,
      ),
      token: args['token'] as String?,
      userid: int.tryParse(args['userid']?.toString() ?? ''),
      mid: args['mid'] as String?,
      dfid: args['dfid'] as String?,
    );
    api.httpClient.innerClient.close();
    api.httpClient.innerClient = AndroidClient();
    emit('done', await run(api, args));
  } catch (_) {
    // Exceptions may contain an authenticated URL. Return only a status.
    emit('error', {});
  } finally {
    api?.dispose();
  }
}
