"""Host-fixture validation only; these tests do not run Android or a private server."""
import concurrent.futures
import json
import threading
import unittest
import urllib.error
import urllib.request
import uuid
from p14_native_generation_stub import server, CONVERSATIONS

class FixtureProtocolTest(unittest.TestCase):
    def setUp(self):
        self.http = server(0)
        self.thread = threading.Thread(target=self.http.serve_forever, daemon=True)
        self.thread.start()
        self.base = 'http://127.0.0.1:' + str(self.http.server_port)

    def tearDown(self):
        self.http.shutdown(); self.http.server_close(); self.thread.join()

    def request(self, path, device='A', payload=None, cid=None, extra=None):
        headers = {'Authorization': 'Bearer synthetic-device-' + device}
        if cid: headers['X-P14-Conversation-ID'] = cid
        headers.update(extra or {})
        req = urllib.request.Request(self.base + path, headers=headers,
            data=None if payload is None else json.dumps(payload).encode())
        try:
            with urllib.request.urlopen(req, timeout=20) as response:
                return response.status, response.headers, response.read().decode()
        except urllib.error.HTTPError as error:
            return error.code, error.headers, error.read().decode()

    def turn(self, device, cid):
        mid = str(uuid.uuid4()); text = device + ':' + cid + ':native-send'
        rest = {'message_id': mid, 'text': text, 'client_operation_id': 'op-' + mid}
        completion = {'model': 'p14-hermes', 'stream': True, 'p14_message_id': mid,
            'messages': [{'role': 'user', 'content': text}]}
        with concurrent.futures.ThreadPoolExecutor(2) as pool:
            first = pool.submit(self.request, '/v1/conversations/' + cid + '/messages', device, rest, cid)
            second = pool.submit(self.request, '/v1/chat/completions', device, completion, cid)
            rest_response = first.result(); stream_response = second.result()
        self.assertEqual(503 if device == 'B' else 200, rest_response[0])
        self.assertEqual(200, stream_response[0])
        self.assertEqual('1', stream_response[1]['X-P14-Conversation-Resume'])
        chunks = [json.loads(line[6:]) for line in stream_response[2].splitlines()
                  if line.startswith('data: ') and line != 'data: [DONE]']
        self.assertEqual('deterministic final:' + text,
            ''.join(c['choices'][0]['delta'].get('content', '') for c in chunks))
        self.assertEqual({'final-' + mid}, {c['id'] for c in chunks})
        self.assertEqual(200, self.request('/v1/conversations/' + cid + '/messages', device, rest, cid)[0])
        row = next(t for t in self.http.fixture_state.evidence()['turns'] if t['message_id'] == mid)
        self.assertEqual(['completion', 'rest'] if device == 'A' else ['rest', 'completion'], row['accepted_order'])
        self.assertEqual(['op-' + mid], row['operation_ids'])
        return mid

    def test_completion_first_both_existing_conversation_kinds(self):
        for cid in CONVERSATIONS: self.turn('A', cid)
        self.assertEqual([], self.http.fixture_state.violations)

    def test_rest_first_lost_ack_retries_keep_original_identity(self):
        self.turn('B', 'existing-free-chat')
        self.assertEqual(2, self.http.fixture_state.evidence()['turns'][0]['rest_attempts'])

    def test_two_distinct_credentials_share_same_original_ids_without_forks(self):
        for device in ('A', 'B'):
            for cid in CONVERSATIONS: self.turn(device, cid)
        result = self.http.fixture_state.evidence()
        self.assertEqual(4, len(result['turns']))
        self.assertEqual({'A', 'B'}, {t['device'] for t in result['turns']})
        self.assertEqual(['existing-entry'], result['entry_ids'])
        self.assertEqual(set(CONVERSATIONS), set(result['conversation_ids']))
        self.assertEqual([], result['violations'])
        events = self.http.fixture_state.events
        self.assertEqual(8, len(events))
        self.assertEqual(list(range(1, 9)), [e['sync_seq'] for e in events])

    def test_local_session_fallback_and_new_conversation_are_rejected(self):
        self.assertEqual(422, self.request('/v1/chat/completions', payload={},
            cid='existing-free-chat', extra={'X-Session-ID': 'local-native-uuid'})[0])
        self.assertEqual(422, self.request('/v1/conversations', payload={})[0])
        self.assertEqual([], self.http.fixture_state.evidence()['turns'])

    def test_unrecognized_credentials_or_conversation_fail_closed(self):
        self.assertEqual(401, self.request('/v1/entries', device='unknown')[0])
        self.assertEqual(404, self.request('/v1/remote-runtime/session', cid='nonexistent')[0])
        self.assertEqual([], self.http.fixture_state.evidence()['turns'])

if __name__ == '__main__': unittest.main(verbosity=2)
