import { formatPhone, profileDetail, profileToOpen, rememberProfile, sortProfiles } from './profiles';

const me = { id: 'u1', name: 'Sunita Patil', self: true };
const kid = { id: 'p2', name: 'Aarav Patil', self: false };
const mother = { id: 'p3', name: 'Kusum Patil', self: false };

describe('profiles', () => {
  it('opens the only profile without asking', async () => expect(await profileToOpen('u1', [me])).toBe(me));
  it('asks when there are several and none was chosen', async () => expect(await profileToOpen('u1', [me, kid])).toBeNull());
  it('opens the remembered one, per account', async () => {
    await rememberProfile('u1', 'p2');
    expect(await profileToOpen('u1', [me, kid])).toBe(kid);
    expect(await profileToOpen('u9', [me, kid])).toBeNull();
  });
  it('ignores a remembered profile that is gone', async () => {
    await rememberProfile('u1', 'gone');
    expect(await profileToOpen('u1', [me, kid])).toBeNull();
  });
  it('hospital records show hospital and patient number (DEV-022)', () => {
    expect(profileDetail({ id: 'p9', name: 'Aarav', self: false, hospital: 'Shree Sai Hospital', number: 'SSH1/2627/000013' }))
      .toBe('Shree Sai Hospital · SSH1/2627/000013');
    expect(profileDetail(me)).toBe('');
  });
  it('no profiles → nothing to open', async () => expect(await profileToOpen('u1', [])).toBeNull());
  it('account holder first, then by name', () =>
    expect(sortProfiles([mother, kid, me]).map((p) => p.id)).toEqual(['u1', 'p2', 'p3']));
  it('writes numbers the Indian way', () => {
    expect(formatPhone('+919800000002')).toBe('+91 98000 00002');
    expect(formatPhone('+14155550100')).toBe('+14155550100');
  });
});
