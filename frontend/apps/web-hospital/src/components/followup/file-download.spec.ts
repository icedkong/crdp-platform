import { afterEach, describe, expect, it, vi } from 'vitest';

// E16-T06：下载文件——换 5 分钟签名链接（POST download-url，每次签发写 DOWNLOAD
// 审计）后交给浏览器下载；失败返回 false 由调用方提示（与 AudioPlayer 同口径）。
import { downloadFileById } from './file-download';

const getFileDownloadUrl = vi.fn();
const getResearchDownloadBlob = vi.fn();

vi.mock('#/api/core/file', () => ({
  getFileDownloadUrl: (...args: unknown[]) => getFileDownloadUrl(...args),
  getResearchDownloadBlob: (...args: unknown[]) =>
    getResearchDownloadBlob(...args),
}));

const assign = vi.fn();

afterEach(() => {
  vi.clearAllMocks();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe('e16-t06 downloadFileById', () => {
  it('换签名链接后交给浏览器下载', async () => {
    getFileDownloadUrl.mockResolvedValue({
      url: '/api/hospital/files/download/signed-token',
    });
    vi.stubGlobal('window', { location: { assign } });

    const ok = await downloadFileById('11');

    expect(getFileDownloadUrl).toHaveBeenCalledWith('11');
    expect(assign).toHaveBeenCalledWith(
      '/api/hospital/files/download/signed-token',
    );
    expect(ok).toBe(true);
    vi.unstubAllGlobals();
  });

  it('研究附件通过登录态取流并释放本地下载地址', async () => {
    const url = '/api/hospital/files/download/payload.signature';
    const blob = new Blob(['示例']);
    getFileDownloadUrl.mockResolvedValue({
      url,
      sessionRequired: true,
      originalName: '研究报告（示例）.pdf',
    });
    getResearchDownloadBlob.mockResolvedValue(blob);
    const create = vi.fn(() => 'blob:research');
    const revoke = vi.fn();
    const click = vi
      .spyOn(HTMLAnchorElement.prototype, 'click')
      .mockImplementation(() => {});
    vi.stubGlobal('URL', { createObjectURL: create, revokeObjectURL: revoke });
    vi.useFakeTimers();

    expect(await downloadFileById('11')).toBe(true);
    expect(getResearchDownloadBlob).toHaveBeenCalledWith(url);
    expect(create).toHaveBeenCalledWith(blob);
    expect(click.mock.instances[0]?.download).toBe('研究报告（示例）.pdf');
    vi.runAllTimers();
    expect(revoke).toHaveBeenCalledWith('blob:research');
  });

  it('签发失败返回 false（不跳转），由调用方提示', async () => {
    getFileDownloadUrl.mockRejectedValue(new Error('40300'));
    vi.stubGlobal('window', { location: { assign } });

    const ok = await downloadFileById('11');

    expect(ok).toBe(false);
    expect(assign).not.toHaveBeenCalled();
    vi.unstubAllGlobals();
  });
});
