#!/usr/bin/env python3
"""Synthetic protocol fixture only. Contains no server implementation or private data."""
import argparse
import datetime
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, parse_qs

STAMP = '2026-12-12T00:00:00Z'
CONVERSATIONS = {'existing-entry-chat': 'existing-entry', 'existing-free-chat': None}
TOKENS = {'synthetic-device-A': 'A', 'synthetic-device-B': 'B'}

class State:
    def __init__(self):
        self.condition = threading.Condition()
        self.turns = {}
        self.violations = []
        self.events = []

    def event(self, turn, assistant=False):
        mid = ('final-' if assistant else '') + turn['message_id']
        if any(e['entity_id'] == mid for e in self.events): return
        seq = len(self.events) + 1
        event_stamp = (datetime.datetime(2026, 12, 12, tzinfo=datetime.timezone.utc) + datetime.timedelta(seconds=seq)).isoformat().replace('+00:00', 'Z')
        self.events.append({'event_id': 'synthetic-event-' + str(seq), 'sync_seq': seq,
            'event_type': 'conversation.message.created', 'entity_type': 'message', 'entity_id': mid,
            'occurred_at': event_stamp, 'payload': {'conversation': {'conversation_id': turn['conversation_id'],
                'entry_id': turn['entry_id'], 'created_at': STAMP}, 'message': {'message_id': mid,
                'conversation_id': turn['conversation_id'], 'role': 'assistant' if assistant else 'user',
                'body_text': turn['final'] if assistant else turn['text'], 'revision': 1,
                'tombstone': False, 'created_at': event_stamp, 'attachments': []}}})

    def evidence(self):
        with self.condition:
            return {'entry_ids': ['existing-entry'], 'conversation_ids': list(CONVERSATIONS),
                    'turns': list(self.turns.values()), 'violations': self.violations[:]}

class Handler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def log_message(self, *_):
        pass

    def reply(self, code, body, resume=None, content_type='application/json'):
        data = body.encode() if isinstance(body, str) else json.dumps(body).encode()
        self.send_response(code)
        self.send_header('Content-Type', content_type)
        self.send_header('Content-Length', str(len(data)))
        if resume:
            self.send_header('X-P14-Conversation-Resume', '1')
            self.send_header('X-P14-Conversation-ID', resume)
        self.end_headers()
        if content_type == 'text/event-stream':
            for frame in data.split(b'\n\n'):
                if frame:
                    self.wfile.write(frame + b'\n\n'); self.wfile.flush(); time.sleep(1.0)
        else:
            self.wfile.write(data)
            self.wfile.flush()

    def do_GET(self):
        self.handle_request(False)

    def do_POST(self):
        self.handle_request(True)

    def handle_request(self, post):
        state = self.server.fixture_state
        path = urlsplit(self.path).path
        query = parse_qs(urlsplit(self.path).query)
        if path == '/__evidence' and not post:
            if self.headers.get('X-Synthetic-Fixture') != 'p14-native-generation':
                return self.reply(403, {})
            return self.reply(200, state.evidence())
        device = TOKENS.get(self.headers.get('Authorization', '').removeprefix('Bearer '))
        if device is None:
            return self.reply(401, {})
        payload = json.loads(self.rfile.read(int(self.headers.get('Content-Length', '0'))) or b'{}') if post else {}
        if path == '/v1/remote-runtime/session' and not post:
            cid = self.headers.get('X-P14-Conversation-ID')
            if cid not in CONVERSATIONS:
                return self.reply(404, {})
            return self.reply(200, {'conversation_id': cid, 'entry_id': CONVERSATIONS[cid]}, cid)
        if path == '/v1/remote-manifest' and not post:
            return self.reply(200, {'schema_version': 'p14.remote-manifest/v1', 'manifest_version': 1,
                'minimum_client_protocol': 1, 'maximum_client_protocol': 1, 'compatibility': 'COMPATIBLE',
                'enabled_views': ['chat', 'inbox'], 'message_capabilities': ['text']})
        if path == '/v1/entries' and not post:
            return self.reply(200, {'items': [], 'total': 0, 'offset': 0,
                'limit': int(query.get('limit', ['50'])[0]), 'has_more': False})
        if path == '/v1/bootstrap/entries' and not post:
            return self.reply(200, {'items': [], 'watermark': 0, 'snapshot_at': STAMP, 'has_more': False})
        if path == '/v1/sync/events' and not post:
            with state.condition:
                after = int(query.get('after', ['0'])[0])
                events = [e for e in state.events if e['sync_seq'] > after]
                return self.reply(200, {'events': events, 'next_after': len(state.events), 'watermark': len(state.events), 'has_more': False})
        if path == '/v1/notifications' and not post:
            return self.reply(200, [])
        # Match the authenticated native ActivityProjection read, not arbitrary control routes.
        activity_cid = next((cid for cid in CONVERSATIONS
                             if path == f'/v1/conversations/{cid}/activities'), None)
        if activity_cid is not None and not post:
            try:
                limit = int(query.get('limit', ['100'])[0])
                if set(query) - {'limit'} or not 1 <= limit <= 500:
                    raise ValueError()
            except ValueError:
                return self.violation('invalid synthetic activities query')
            with state.condition:
                completed = [turn for turn in reversed(list(state.turns.values()))
                             if turn['conversation_id'] == activity_cid and turn['final']]
                activities = [
                    {'activity_id': 'synthetic-activity-' + turn['message_id'],
                     'entry_id': CONVERSATIONS[activity_cid], 'conversation_id': activity_cid,
                     'kind': 'chat_generation', 'state': 'completed', 'phase': 'synthetic final',
                     'progress_percent': 100, 'backend_ref': {}, 'result_ref': None,
                     'interaction_id': None, 'revision': 1, 'created_at': STAMP, 'updated_at': STAMP}
                    for turn in completed[:limit]
                ]
            return self.reply(200, activities)
        if path.startswith('/v1/conversations/') and path.endswith('/messages'):
            cid = path.split('/')[3]
            if cid not in CONVERSATIONS:
                return self.reply(404, {})
            if not post:
                seed = {'message_id': 'seed-' + cid, 'conversation_id': cid, 'role': 'assistant',
                        'body_text': 'synthetic existing history', 'tombstone': False, 'attachments': []}
                with state.condition:
                    history = [seed]
                    for turn in state.turns.values():
                        if turn['conversation_id'] == cid and turn['final']:
                            history.extend([{'message_id': turn['message_id'], 'conversation_id': cid,
                                'role': 'user', 'body_text': turn['text'], 'tombstone': False, 'attachments': []},
                                {'message_id': 'final-' + turn['message_id'], 'conversation_id': cid,
                                 'role': 'assistant', 'body_text': turn['final'], 'tombstone': False, 'attachments': []}])
                offset = int(query.get('offset', ['0'])[0]); limit = int(query.get('limit', ['50'])[0])
                page = list(reversed(history))[offset:offset+limit]
                return self.reply(200, {'conversation_id': cid, 'entry_id': CONVERSATIONS[cid],
                    'items': page, 'next_offset': offset+len(page), 'has_more': offset+len(page) < len(history)})
            if self.headers.get('X-P14-Conversation-ID') != cid:
                return self.violation('REST missing exact conversation header')
            return self.turn(state, device, cid, payload, False)
        if path == '/v1/chat/completions' and post:
            cid = self.headers.get('X-P14-Conversation-ID')
            if cid not in CONVERSATIONS or self.headers.get('X-Session-ID') is not None:
                return self.violation('completion missing exact ID or leaked local session ID')
            if payload.get('stream') is not True or payload.get('model') != 'p14-hermes':
                return self.violation('native SSE/model missing')
            if payload.get('p14_snapshot_stream') is not True:
                return self.violation('native snapshot negotiation missing')
            users = [m for m in payload.get('messages', []) if m.get('role') == 'user']
            content = users[-1].get('content', '') if users else ''
            if isinstance(content, list):
                content = ''.join(p.get('text', '') for p in content if p.get('type') == 'text')
            return self.turn(state, device, cid, {'message_id': payload.get('p14_message_id'), 'text': content}, True)
        return self.violation(self.command + ' ' + path)

    def violation(self, detail):
        with self.server.fixture_state.condition:
            self.server.fixture_state.violations.append(detail)
        return self.reply(422, {'detail': 'unexpected synthetic protocol request'})

    def turn(self, state, device, cid, body, completion):
        mid, text = body.get('message_id'), body.get('text')
        if not mid or not text or not text.startswith(device + ':'):
            return self.violation('message identity/text missing')
        with state.condition:
            key = cid + ':' + mid
            turn = state.turns.setdefault(key, {'conversation_id': cid, 'entry_id': CONVERSATIONS[cid],
                'message_id': mid, 'device': device, 'text': text, 'rest_attempts': 0,
                'completion_attempts': 0, 'accepted_order': [], 'operation_ids': [], 'final': None})
            if (turn['text'], turn['device']) != (text, device):
                return self.reply(409, {})
            if completion:
                turn['completion_attempts'] += 1
                if device == 'B' and not state.condition.wait_for(lambda: turn['rest_attempts'] > 0, timeout=15):
                    return self.reply(503, {'detail': 'REST-first schedule timeout'})
                if 'completion' not in turn['accepted_order']: turn['accepted_order'].append('completion')
                turn['final'] = 'deterministic final:' + text
                state.event(turn); state.event(turn, assistant=True)
                state.condition.notify_all()
            else:
                turn['rest_attempts'] += 1
                op = body.get('client_operation_id')
                if not op: return self.violation('REST operation ID missing')
                if op not in turn['operation_ids']: turn['operation_ids'].append(op)
                if device == 'A' and not state.condition.wait_for(lambda: turn['final'] is not None, timeout=15):
                    return self.reply(503, {'detail': 'completion-first schedule timeout'})
                if 'rest' not in turn['accepted_order']: turn['accepted_order'].append('rest')
                state.event(turn)
                state.condition.notify_all()
                # Simulated lost acknowledgement after committing B's first REST acceptance.
                if device == 'B' and turn['rest_attempts'] == 1:
                    return self.reply(503, {'detail': 'synthetic lost REST reply'})
        if not completion:
            return self.reply(200, {'message_id': mid, 'conversation_id': cid, 'sync_seq': 0}, cid)
        result = turn['final']
        chunks = [{'role': 'assistant'},
                  {'p14_text_snapshot': 'synthetic initial draft:' + text},
                  {'p14_text_snapshot': 'synthetic rewritten draft:' + text},
                  {'p14_text_snapshot': result, 'p14_snapshot_final': '1'}]
        wire = ''.join('data: ' + json.dumps({'id': 'final-' + mid, 'object': 'chat.completion.chunk',
            'created': 0, 'model': 'p14-hermes', 'choices': [{'index': 0, 'delta': delta, 'finish_reason': None}]}) + '\n\n' for delta in chunks)
        wire += 'data: ' + json.dumps({'id': 'final-' + mid, 'object': 'chat.completion.chunk', 'created': 0,
            'model': 'p14-hermes', 'choices': [{'index': 0, 'delta': {}, 'finish_reason': 'stop'}]}) + '\n\ndata: [DONE]\n\n'
        return self.reply(200, wire, cid, 'text/event-stream')

def server(port):
    http = ThreadingHTTPServer(('127.0.0.1', port), Handler)
    http.fixture_state = State()
    return http

if __name__ == '__main__':
    parser = argparse.ArgumentParser(); parser.add_argument('--port', type=int, default=18514)
    args = parser.parse_args()
    http = server(args.port)
    print('synthetic loopback fixture ready', flush=True)
    try: http.serve_forever()
    finally: http.server_close()
