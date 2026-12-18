import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { categoryText, fileProblem, labProblem, labStatusText, newUploadId, sizeText } from './lab';

describe('lab on the web', () => {
  it('checks the chosen file before uploading', () => {
    expect(fileProblem(null)).toBe('errLabFileMissing');
    expect(fileProblem({ size: 0, type: 'application/pdf', name: 'a.pdf' })).toBe('errLabFileMissing');
    expect(fileProblem({ size: 11 * 1024 * 1024, type: 'application/pdf', name: 'a.pdf' })).toBe('errLabFileTooLarge');
    expect(fileProblem({ size: 10, type: 'text/plain', name: 'a.txt' })).toBe('errLabFileType');
    expect(fileProblem({ size: 10, type: '', name: 'photo.JPG' })).toBeNull();
    expect(fileProblem({ size: 10, type: 'image/png', name: 'x' })).toBeNull();
  });
  it('makes upload ids the server accepts', () => {
    const a = newUploadId();
    expect(a).toMatch(/^[A-Za-z0-9_-]{8,64}$/);
    expect(newUploadId()).not.toBe(a);
  });
  it('words', () => {
    expect(categoryText('IMAGING', 'en')).toBe('X-ray and scans');
    expect(labStatusText('RESULTED', 'mr')).toMatch(/[\u0900-\u097F]/);
    expect(sizeText(1_300_000)).toBe('1.2 MB');
    expect(sizeText(300)).toBe('1 kB');
    expect(labProblem(new ApiProblem(413, {}), 'en')).toMatch(/10 MB/);
    expect(labProblem(new ApiProblem(422, { code: 'lab-correction-reason' }), 'en')).toMatch(/reason/);
  });
});
