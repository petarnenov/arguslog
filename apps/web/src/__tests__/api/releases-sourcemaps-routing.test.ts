import { afterEach, describe, expect, it, vi } from 'vitest';

import { updateIssueAssignee, updateIssueStatus } from '../../api/issues';
import { getRelease, listIssuesIntroducedInRelease, updateRelease } from '../../api/releases';
import {
  createSourceMapUpload,
  deleteSourceMap,
  listSourceMaps,
  uploadFileToPresignedUrl,
} from '../../api/sourcemaps';
import {
  createMyAlertRouting,
  deleteMyAlertRouting,
  listMyAlertRouting,
  updateMyAlertRouting,
} from '../../api/userAlertRouting';

interface SentRequest {
  path: string;
  method: string;
  body: unknown;
}

function captureRequest(responseBody: unknown = {}): () => SentRequest {
  const fetchMock = vi.fn(
    async (_url: string, _init?: RequestInit) =>
      new Response(JSON.stringify(responseBody), { status: 200 }),
  );
  vi.stubGlobal('fetch', fetchMock);
  return () => {
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0]!;
    return {
      path: new URL(url, 'http://localhost').pathname,
      method: init?.method ?? 'GET',
      body: init?.body ? JSON.parse(String(init.body)) : undefined,
    };
  };
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('releases api client', () => {
  it('getRelease GETs one release', async () => {
    const sent = captureRequest({ id: 7, version: '1.0.0' });
    await expect(getRelease(5, 7)).resolves.toEqual({ id: 7, version: '1.0.0' });
    expect(sent()).toEqual({ path: '/api/v1/projects/5/releases/7', method: 'GET' });
  });

  it('updateRelease wraps a bare version string', async () => {
    const sent = captureRequest();
    await updateRelease(5, 7, '1.0.1');
    expect(sent()).toEqual({
      path: '/api/v1/projects/5/releases/7',
      method: 'PUT',
      body: { version: '1.0.1' },
    });
  });

  it('updateRelease sends the metadata unchanged', async () => {
    const sent = captureRequest();
    await updateRelease(5, 7, { version: '1.0.1', gitSha: null });
    expect(sent().body).toEqual({ version: '1.0.1', gitSha: null });
  });

  it('listIssuesIntroducedInRelease GETs the issues of the release', async () => {
    const sent = captureRequest([]);
    await expect(listIssuesIntroducedInRelease(5, 7)).resolves.toEqual([]);
    expect(sent()).toEqual({ path: '/api/v1/projects/5/releases/7/issues', method: 'GET' });
  });
});

describe('issues api client', () => {
  it('updateIssueStatus PATCHes the status', async () => {
    const sent = captureRequest();
    await updateIssueStatus(5, 9, 'resolved');
    expect(sent()).toEqual({
      path: '/api/v1/projects/5/issues/9',
      method: 'PATCH',
      body: { status: 'resolved' },
    });
  });

  it('updateIssueAssignee sends null to clear the assignee', async () => {
    const sent = captureRequest();
    await updateIssueAssignee(5, 9, null);
    expect(sent()).toEqual({
      path: '/api/v1/projects/5/issues/9/assignee',
      method: 'PATCH',
      body: { userId: null },
    });
  });
});

describe('alert routing api client', () => {
  const override = { projectId: null, destinationId: 3, mode: 'replace' as const };

  it('listMyAlertRouting GETs the overrides of the organization', async () => {
    const sent = captureRequest([]);
    await expect(listMyAlertRouting(42)).resolves.toEqual([]);
    expect(sent()).toEqual({ path: '/api/v1/orgs/42/me/alert-routing', method: 'GET' });
  });

  it('createMyAlertRouting POSTs the override', async () => {
    const sent = captureRequest();
    await createMyAlertRouting(42, override);
    expect(sent()).toEqual({
      path: '/api/v1/orgs/42/me/alert-routing',
      method: 'POST',
      body: override,
    });
  });

  it('updateMyAlertRouting PATCHes the override', async () => {
    const sent = captureRequest();
    await updateMyAlertRouting(42, 8, override);
    expect(sent()).toEqual({
      path: '/api/v1/orgs/42/me/alert-routing/8',
      method: 'PATCH',
      body: override,
    });
  });

  it('deleteMyAlertRouting DELETEs the override', async () => {
    const sent = captureRequest();
    await deleteMyAlertRouting(42, 8);
    expect(sent()).toEqual({ path: '/api/v1/orgs/42/me/alert-routing/8', method: 'DELETE' });
  });
});

describe('source maps api client', () => {
  it('listSourceMaps GETs the artifacts of the release', async () => {
    const sent = captureRequest([]);
    await expect(listSourceMaps(5, 7)).resolves.toEqual([]);
    expect(sent()).toEqual({ path: '/api/v1/projects/5/releases/7/sourcemaps', method: 'GET' });
  });

  it('deleteSourceMap DELETEs the artifact', async () => {
    const sent = captureRequest();
    await deleteSourceMap(5, 7, 11);
    expect(sent()).toEqual({
      path: '/api/v1/projects/5/releases/7/sourcemaps/11',
      method: 'DELETE',
    });
  });

  it('createSourceMapUpload POSTs the file description', async () => {
    const sent = captureRequest();
    const description = { originalPath: 'app.js.map', sha256: 'a'.repeat(64), sizeBytes: 4 };
    await createSourceMapUpload(5, 7, description);
    expect(sent()).toEqual({
      path: '/api/v1/projects/5/releases/7/sourcemaps',
      method: 'POST',
      body: description,
    });
  });
});

describe('uploadFileToPresignedUrl', () => {
  class FakeXhr {
    static last: FakeXhr;
    status = 0;
    statusText = '';
    responseText = '';
    upload: { onprogress?: (event: Partial<ProgressEvent>) => void } = {};
    onload?: () => void;
    onerror?: () => void;
    onabort?: () => void;
    open = vi.fn();
    setRequestHeader = vi.fn();
    send = vi.fn();

    constructor() {
      FakeXhr.last = this;
    }

    finish(status: number, statusText = '') {
      this.status = status;
      this.statusText = statusText;
      this.onload?.();
    }
  }

  const url = 'http://storage.test/upload';
  const file = new File(['maps'], 'app.js.map');

  function startUpload(onProgress?: (loaded: number, total: number) => void) {
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
    const done = uploadFileToPresignedUrl(url, file, onProgress);
    return { done, xhr: FakeXhr.last };
  }

  it('PUTs the file as binary and reports the progress', async () => {
    const onProgress = vi.fn();
    const { done, xhr } = startUpload(onProgress);
    xhr.upload.onprogress?.({ lengthComputable: true, loaded: 1, total: 4 });
    xhr.finish(200);

    await expect(done).resolves.toBeUndefined();
    expect(xhr.open).toHaveBeenCalledWith('PUT', url);
    expect(xhr.setRequestHeader).toHaveBeenCalledWith('Content-Type', 'application/octet-stream');
    expect(xhr.send).toHaveBeenCalledWith(file);
    expect(onProgress.mock.calls).toEqual([
      [1, 4],
      [4, 4],
    ]);
  });

  it('rejects when the storage refuses the upload', async () => {
    const { done, xhr } = startUpload();
    xhr.finish(403, 'Forbidden');
    await expect(done).rejects.toThrow('HTTP 403');
  });

  it('rejects on a network error', async () => {
    const { done, xhr } = startUpload();
    xhr.onerror?.();
    await expect(done).rejects.toThrow('Network error during upload');
  });

  it('rejects when the upload is aborted', async () => {
    const { done, xhr } = startUpload();
    xhr.onabort?.();
    await expect(done).rejects.toThrow('Upload aborted');
  });
});
