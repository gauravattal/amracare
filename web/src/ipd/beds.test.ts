import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { bedProblem, parseBedCodes, STATE_KEY, STATE_ORDER } from './beds';

describe('parseBedCodes', () => {
  it('reads single codes and ranges', () => {
    expect(parseBedCodes('B1-B4, icu-1')).toEqual(['B1', 'B2', 'B3', 'B4', 'ICU-1']);
    expect(parseBedCodes('1-3')).toEqual(['1', '2', '3']);
    expect(parseBedCodes('G01-G03')).toEqual(['G01', 'G02', 'G03']);
    expect(parseBedCodes('B8-10')).toEqual(['B8', 'B9', 'B10']);
  });
  it('refuses what cannot be read, repeats and too many', () => {
    expect(parseBedCodes('')).toBeNull();
    expect(parseBedCodes('B5-B2')).toBeNull();
    expect(parseBedCodes('B1, b1')).toBeNull();
    expect(parseBedCodes('B1-B61')).toBeNull();
    expect(parseBedCodes('bed one!')).toBeNull();
  });
});

describe('states and errors', () => {
  it('names every board state, in the board order', () => {
    expect(new Set(STATE_ORDER)).toEqual(new Set(Object.keys(STATE_KEY)));
  });
  it('turns server codes into words', () => {
    expect(bedProblem(new ApiProblem(422, { code: 'bed-block-reason' }), 'en')).toMatch(/why/i);
    expect(bedProblem(new ApiProblem(403, { code: 'forbidden' }), 'en')).not.toBe('');
    expect(bedProblem(new Error('x'), 'mr')).not.toBe('');
  });
});
