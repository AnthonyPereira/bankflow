import { createSseParser, SseEvent } from './sse-parser';

describe('createSseParser', () => {
  function setup() {
    const events: SseEvent[] = [];
    return { events, push: createSseParser((event) => events.push(event)) };
  }

  it('lit un événement complet', () => {
    const { events, push } = setup();
    push('event: notification\nid: n1\ndata: {"a":1}\n\n');
    expect(events).toEqual([{ event: 'notification', id: 'n1', data: '{"a":1}' }]);
  });

  it('assemble un événement coupé en plusieurs morceaux', () => {
    const { events, push } = setup();
    push('event: notif');
    push('ication\ndata: sal');
    push('ut\n');
    expect(events).toEqual([]);
    push('\n');
    expect(events).toEqual([{ event: 'notification', id: undefined, data: 'salut' }]);
  });

  it('accepte les fins de ligne \\r\\n, même coupées entre deux morceaux', () => {
    const { events, push } = setup();
    push('event: ready\r\ndata: {}\r\n\r\n');
    push('data: a\r');
    push('\ndata: b\r\n\r\n');
    expect(events).toEqual([
      { event: 'ready', id: undefined, data: '{}' },
      { event: 'message', id: undefined, data: 'a\nb' },
    ]);
  });

  it('concatène plusieurs lignes data avec un saut de ligne', () => {
    const { events, push } = setup();
    push('data: un\ndata:deux\ndata:  trois\n\n');
    expect(events[0].data).toBe('un\ndeux\n trois');
  });

  it('ignore les commentaires et les événements sans données', () => {
    const { events, push } = setup();
    push(': ping\n\n');
    push(': ping\nevent: ready\ndata: {}\n\n');
    expect(events).toEqual([{ event: 'ready', id: undefined, data: '{}' }]);
  });

  it('ignore les champs inconnus', () => {
    const { events, push } = setup();
    push('retry: 1000\ndata\ndata: x\n\n');
    expect(events[0].data).toBe('\nx');
  });
});
