"""Check captured screens and the two alert actions against the local demo data."""
from pathlib import Path
import xml.etree.ElementTree as ET
import re
import struct


def screen(number):
    file = next(Path('artifacts/logs').glob(f'ui-{number:02d}-*.xml'))
    nodes = list(ET.parse(file).iter('node'))
    ids = {n.get('resource-id', '').split('/')[-1] for n in nodes}
    text = '\n'.join(n.get('text', '') for n in nodes)
    return ids, text, nodes


def bounds(node):
    return tuple(map(int, re.findall(r'\d+', node.get('bounds'))))


def element(index, name):
    return next(n for n in screen(index)[2] if n.get('resource-id', '').endswith('/' + name))


def complete_rows(index):
    bottom = bounds(element(index, 'home_bottom_nav'))[1]
    return sum(1 for n in screen(index)[2] if n.get('resource-id', '').endswith('/home_row_content')
               and bounds(n)[3] < bottom)


def check_actions(index):
    nodes = screen(index)[2]
    by_id = {node.get('resource-id', '').split('/')[-1]: node for node in nodes}
    controls = [by_id[name] for name in ('alert_silence', 'alert_acknowledge')]
    labels = [by_id[name] for name in ('alert_silence_label', 'alert_acknowledge_label')]
    assert [n.get('text') for n in labels] == ['Silence', 'Acknowledge'], index
    for control, label in zip(controls, labels):
        l, t, r, b = bounds(control)
        x1, y1, x2, y2 = bounds(label)
        assert l <= x1 < x2 <= r and t < y1 < y2 < b, (index, 'clipped label', bounds(label))
    heights = [bounds(n)[3] - bounds(n)[1] for n in labels]
    assert max(heights) <= 1.2 * min(heights), (index, 'wrapped action', heights)
    a, b = map(bounds, controls)
    assert a[2] <= b[0] or a[3] <= b[1] or b[2] <= a[0], (index, 'overlap')
    assert abs(a[1] - b[1]) <= 1 and abs(a[3] - b[3]) <= 1, (index, 'actions must share a row', a, b)
    assert abs((a[2] - a[0]) - (b[2] - b[0])) <= 2, (index, 'actions must have equal widths', a, b)
    assert all(by_id[name].get('text') for name in ('alert_silence_hint', 'alert_acknowledge_hint')), index
    assert all(n.get('enabled') == 'true' and n.get('content-desc') for n in controls)
    assert bounds(by_id['alert_scroll'])[3] <= min(a[1], b[1])
    return a, b


def check_message_end(index):
    _, top, _, bottom = bounds(element(index, 'alert_scroll'))
    _, y1, _, y2 = bounds(element(index, 'alert_message'))
    _, t1, _, t2 = bounds(element(index, 'alert_meta_time'))
    assert top <= y1 < y2 < t1 < t2 < bottom, (index, 'end of message outside viewport')


for index in range(1, 36):
    png = next(Path('artifacts/screenshots').glob(f'{index:02d}-*.png')).read_bytes()
    assert png.startswith(b'\x89PNG\r\n\x1a\n') and png.endswith(b'IEND\xaeB`\x82'), (index, 'incomplete PNG')
    expected_size = (880, 1540) if index in (33, 34, 35) else (880, 1760) if index in (17, 19, 29, 30) else (1080, 2340)
    assert struct.unpack('>II', png[16:24]) == expected_size, (index, 'unexpected device size', struct.unpack('>II', png[16:24]))

for index, expected in {
    1: 'home_pinned_card', 2: 'home_pinned_card', 3: 'home_channel_filter',
    4: 'reader_channel_chip', 5: 'channel_card_quick_actions', 6: 'channel_history_status',
    7: 'channel_options_display_name', 8: 'settings_content', 9: 'settings_priority_badge',
    12: 'home_row_content', 13: 'channel_options_unsubscribe', 14: 'home_pinned_card',
    15: 'home_scope', 18: 'settings_row_segments', 19: 'alert_meta_time', 30: 'alert_meta_time',
    20: 'detail_channel_title', 21: 'channel_options_summary', 22: 'button1',
    23: 'home_scope', 24: 'history_search', 25: 'history_list',
    26: 'reader_acknowledge', 27: 'home_pinned_card',
}.items():
    assert expected in screen(index)[0], (index, expected)

for index, count in [(1, 5), (2, 3), (3, 3), (12, 1)]:
    assert f'· {count}' in screen(index)[1], (index, count)

assert 'home_pinned_card' not in screen(12)[0]
assert 'home_pinned_card' not in screen(15)[0]
large = check_actions(17)
assert large == check_actions(19)
assert check_actions(29) == check_actions(30)
assert check_actions(34) == check_actions(35)
assert 'تعذّر نشر' in screen(34)[1] and 'demo-notveryimportant' in screen(34)[1]
assert element(34, 'alert_scroll').get('scrollable') == 'true'
assert 'alert_meta_time' not in screen(34)[0] and 'alert_channel_name' not in screen(35)[0]
mixed = element(35, 'alert_message').get('text')
assert all(part in mixed for part in ('api-gateway', 'feat/checkout-3.7', '192.0.2.14:443',
                                      '503 (Service unavailable)', 'ثلاث محاولات', '12:45 UTC'))
for index in (10, 16, 19, 28, 30, 35):
    check_message_end(index)
assert 'توقّف الخادم' in screen(28)[1] and 'توقّف الخادم' in screen(29)[1]
assert 'alert_message' in screen(17)[0] and 'alert_message' in screen(29)[0]
_, large_text, large_nodes = screen(17)
assert 'Silence' in large_text and 'Acknowledge' in large_text
assert large[0][2] < large[1][0]
assert 'home_history' in screen(1)[0] and 'home_clear_filter' in screen(3)[0]
assert 'history_clear' in screen(25)[0] and 'Undo' in screen(15)[1]
assert 'Tags' in screen(5)[1] and 'Tags' in screen(4)[1]
assert large[0][2] - large[0][0] > 0 and large[1][2] - large[1][0] > 0
assert 'reader_keep_active' not in screen(4)[0]
assert 'Inbox · 5' in screen(14)[1] and 'Inbox · 4' in screen(15)[1]
assert 'P2' in screen(9)[1] and 'System' in screen(18)[1]
assert 'demo-urgent-alerts-7f3k' in screen(20)[1] and 'demo-urgent-alerts-7f3k' in screen(22)[1]
assert 'channel_options_source' in screen(13)[0]
assert 'P5' in screen(21)[1] and 'P1' in screen(21)[1]
assert 'Inbox · 5' in screen(23)[1] and 'إعادة تشغيل' in screen(23)[1]
assert 'فشل نشر' in screen(24)[1] and 'provider.internal' in screen(24)[1]
assert 'Deploy finished' in screen(25)[1] and 'فشل نشر' not in screen(25)[1]
assert 'Restore to Inbox' in screen(26)[1] and 'فشل نشر' in screen(26)[1]
assert 'Inbox · 5' in screen(27)[1]
assert complete_rows(31) > complete_rows(1), (complete_rows(1), complete_rows(31))
assert 'home_row_compact_priority' in screen(31)[0]
assert 'Build completed' in screen(32)[1]
assert bounds(element(32, 'home_footer'))[3] < bounds(element(32, 'home_bottom_nav'))[1]
assert 'channel_card_copy' not in screen(5)[0] and 'reader_copy' in screen(4)[0]
assert bounds(element(5, 'detail_notification_list'))[3] <= bounds(element(5, 'detail_composer_container'))[1]
assert 'Identity' in screen(7)[1] and 'Subscription' in screen(13)[1]
for index in (13, 33):
    assert bounds(element(index, 'channel_options_unsubscribe'))[3] < bounds(element(index, 'channel_options_actions'))[1]
    assert bounds(element(index, 'channel_options_scroll'))[3] <= bounds(element(index, 'channel_options_actions'))[1]
assert 'Test alert' in screen(16)[1] and 'Test alert' not in screen(10)[1]
assert 'فشل نشر' in screen(10)[1]
for index in (10, 16, 17, 19, 28, 29, 30, 34, 35):
    check_actions(index)
    _, text, nodes = screen(index)
    controls = {n.get('resource-id', '').split('/')[-1] for n in nodes
                if n.get('clickable') == 'true' and n.get('package') == 'io.heckel.ntfy.debug'}
    assert controls == {'alert_silence', 'alert_acknowledge'}, (index, controls)
    assert not any(label in text for label in ('Show details', 'bypass active', 'takeover'))
print('Verified 35 captures, inbox counts, channel isolation, reader, options, settings, alert actions and message ends.')
