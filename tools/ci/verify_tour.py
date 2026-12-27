"""Check captured screens and the two alert actions against the local demo data."""
from pathlib import Path
import xml.etree.ElementTree as ET


def screen(number):
    file = next(Path('artifacts/logs').glob(f'ui-{number:02d}-*.xml'))
    nodes = list(ET.parse(file).iter('node'))
    ids = {n.get('resource-id', '').split('/')[-1] for n in nodes}
    text = '\n'.join(n.get('text', '') for n in nodes)
    return ids, text, nodes


for index, expected in {
    1: 'home_pinned_card', 2: 'home_pinned_card', 3: 'home_channel_filter',
    4: 'reader_channel_chip', 5: 'channel_card_quick_actions', 6: 'channel_history_status',
    7: 'channel_options_display_name', 8: 'settings_content', 9: 'settings_priority_badge',
    12: 'home_row_content', 13: 'channel_options_unsubscribe', 14: 'home_pinned_card',
    15: 'home_scope', 18: 'settings_row_segments', 19: 'alert_meta_time',
}.items():
    assert expected in screen(index)[0], (index, expected)

for index, count in [(1, 5), (2, 3), (3, 3), (12, 1)]:
    assert f'· {count}' in screen(index)[1], (index, count)

assert 'home_pinned_card' not in screen(12)[0]
assert 'home_pinned_card' not in screen(15)[0]
assert 'P2' in screen(9)[1] and 'System' in screen(18)[1]
for index in (10, 16, 17, 19):
    _, text, nodes = screen(index)
    controls = {n.get('resource-id', '').split('/')[-1] for n in nodes
                if n.get('clickable') == 'true' and n.get('package') == 'io.heckel.ntfy.debug'}
    assert controls == {'alert_silence', 'alert_acknowledge'}, (index, controls)
    assert not any(label in text for label in ('Show details', 'bypass active', 'takeover'))
print('Verified inbox counts, channel isolation, reader, options, settings, and alert actions.')
