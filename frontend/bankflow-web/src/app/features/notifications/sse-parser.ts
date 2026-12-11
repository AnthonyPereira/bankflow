export interface SseEvent {
  event: string;
  id?: string;
  data: string;
}

/**
 * Découpe un flux `text/event-stream` reçu par morceaux. Chaque morceau peut couper une ligne ou un
 * événement en deux ; les commentaires (lignes commençant par `:`) sont ignorés.
 */
export function createSseParser(onEvent: (event: SseEvent) => void): (chunk: string) => void {
  let buffer = '';
  let skipLineFeed = false;
  let eventName = '';
  let id: string | undefined;
  let dataLines: string[] = [];

  function dispatch(): void {
    if (dataLines.length > 0) {
      onEvent({ event: eventName || 'message', id, data: dataLines.join('\n') });
    }
    eventName = '';
    id = undefined;
    dataLines = [];
  }

  function processLine(line: string): void {
    if (line === '') {
      dispatch();
      return;
    }
    if (line.startsWith(':')) {
      return;
    }
    const separator = line.indexOf(':');
    const field = separator === -1 ? line : line.slice(0, separator);
    let value = separator === -1 ? '' : line.slice(separator + 1);
    if (value.startsWith(' ')) {
      value = value.slice(1);
    }
    if (field === 'event') {
      eventName = value;
    } else if (field === 'id') {
      id = value;
    } else if (field === 'data') {
      dataLines.push(value);
    }
  }

  return (chunk: string): void => {
    buffer += chunk;
    if (skipLineFeed && buffer.startsWith('\n')) {
      buffer = buffer.slice(1);
    }
    skipLineFeed = false;
    const lines = buffer.split(/\r\n|\n|\r/);
    buffer = lines.pop() ?? '';
    // Un `\r` en fin de morceau peut précéder un `\n` du morceau suivant : un seul saut de ligne.
    skipLineFeed = chunk.endsWith('\r') && buffer === '';
    for (const line of lines) {
      processLine(line);
    }
  };
}
