// DEV-022 Reception desk in the browser: search (EC-01), registration with the duplicate warning (EC-02), no phone
// (EC-03), unknown emergency patient (EC-04), age only (EC-05), newborn (EC-06), identify, and merge for admins.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { BRANCH_MAIN, fakeKeycloak, RECEPTION } from './fake-keycloak';
import { fakePatients } from './fake-patients';

test.use({ serviceWorkers: 'block' });

const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'],
  permissions: ['PATIENT_READ', 'PATIENT_MERGE', 'REPORTS_VIEW', 'AUDIT_VIEW', 'STAFF_MANAGE'] };

async function openReception(page: Page, me: unknown = RECEPTION) {
  await fakeKeycloak(page, me);
  const reg = await fakePatients(page);
  await page.goto('/reception');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Find a patient' })).toBeVisible();
  return reg;
}

test('EC-01: a mobile number lists the whole family; a record opens', async ({ page }) => {
  const reg = await openReception(page);
  await page.getByRole('searchbox', { name: 'Find a patient' }).fill('98000 22001');
  await expect(page.getByRole('status').filter({ hasText: 'patients found' })).toHaveText('3 patients found');
  const results = page.locator('.results li');
  await expect(results).toHaveCount(3);
  await expect(results.nth(1)).toContainText('41 yrs (estimated)');           // EC-05 shown as an estimate
  await expectAccessible(page, 'reception search results');
  expect(reg.requests.at(-1)!.headers()['x-facility-id']).toBe(BRANCH_MAIN.id);

  await page.getByRole('button', { name: 'Open Vandana Gulhane' }).click();
  await expect(page.getByRole('heading', { name: 'Vandana Gulhane' })).toBeFocused();
  await expect(page.locator('.facts')).toContainText('SSH1/2627/000012');
  await expect(page.locator('.facts')).toContainText('Penicillin');
  await expect(page.locator('.facts')).toContainText("Husband's or wife's");
  await expectAccessible(page, 'patient record');
  await page.getByRole('button', { name: 'Back to search' }).click();
  await expect(page.getByRole('searchbox', { name: 'Find a patient' })).toHaveValue('98000 22001');   // the search is kept
});

test('EC-02: a Marathi spelling of a registered patient is caught before saving', async ({ page }) => {
  const reg = await openReception(page);
  await page.getByRole('button', { name: 'Register new patient' }).click();
  await expect(page.getByRole('heading', { name: 'Register new patient' })).toBeFocused();
  await page.getByLabel('Full name').fill('सुनंदा वानखडे');
  await page.getByRole('radio', { name: 'Female' }).check();
  await page.getByLabel('Only the age is known').check();
  await page.getByLabel('Age in years').fill('53');

  const warning = page.getByRole('region', { name: 'This patient may already be registered' });
  await expect(warning).toBeVisible();
  await expect(warning).toContainText('Sunanda Wankhede');
  await expect(warning).toContainText('similar name, age within 2 years');
  await expectAccessible(page, 'registration with duplicate warning');

  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveText(/Check the possible duplicates/);
  expect(reg.requests.filter((r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/patients')).toHaveLength(0);

  // Opening the match is the usual answer...
  await warning.getByRole('button', { name: 'Open Sunanda Wankhede' }).click();
  await expect(page.getByRole('heading', { name: 'Sunanda Wankhede' })).toBeVisible();
});

test('EC-02: after checking, a different person with a similar name is registered', async ({ page }) => {
  const reg = await openReception(page);
  await page.getByRole('button', { name: 'Register new patient' }).click();
  await page.getByLabel('Full name').fill('सुनंदा वानखडे');
  await page.getByRole('radio', { name: 'Female' }).check();
  await page.getByLabel('Date of birth').fill('1990-05-01');
  await page.getByLabel('Mobile number (optional)').fill('98000 55002');
  await page.getByLabel('Whose number is it?').selectOption('CHILD');
  await page.getByLabel('Allergies').fill('Sulfa, dust');
  await page.getByLabel('I checked: this is a different, new patient').check();
  await page.getByRole('button', { name: 'Register', exact: true }).click();

  await expect(page.getByRole('status').filter({ hasText: 'Registered' })).toContainText(/Registered\. Patient number SSH1\/2627\/\d{6}/);
  const post = reg.requests.find((r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/patients')!;
  expect(post.postDataJSON()).toMatchObject({ fullName: 'सुनंदा वानखडे', sex: 'FEMALE', dateOfBirth: '1990-05-01', phone: '98000 55002',
    phoneRelation: 'CHILD', allergies: ['Sulfa', 'dust'], confirmedNew: true });
  expect(post.headers()['idempotency-key']).toBeTruthy();
});

test('EC-03 and EC-05: no phone and only an age', async ({ page }) => {
  await openReception(page);
  await page.getByRole('button', { name: 'Register new patient' }).click();
  await page.getByLabel('Full name').fill('Shantabai Dhote');
  await page.getByRole('radio', { name: 'Female' }).check();
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveText(/Enter the date of birth, or tick/);
  await page.getByLabel('Only the age is known').check();
  await page.getByLabel('Age in years').fill('78');
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Shantabai Dhote' })).toBeVisible();
  await expect(page.locator('.facts')).toContainText('78 yrs (estimated)');
  await expect(page.locator('.facts')).toContainText('No mobile');
});

test('EC-04: unknown emergency patient, then identified', async ({ page }) => {
  await openReception(page);
  await page.getByRole('button', { name: 'Register new patient' }).click();
  await page.getByRole('radio', { name: 'Unknown emergency patient' }).check();
  await expect(page.getByLabel('Full name')).toHaveCount(0);
  await page.getByRole('radio', { name: 'Male', exact: true }).check();
  await page.getByLabel('Age (a guess is fine)').fill('40');
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Unknown male, about 40' })).toBeVisible();
  await expect(page.locator('.facts')).toContainText('TMP1/');
  await expect(page.getByText('Unknown, temporary number')).toBeVisible();

  await page.getByRole('button', { name: 'Identify this patient' }).click();
  await expect(page.getByLabel('Full name')).toHaveValue('');
  await page.getByLabel('Full name').fill('Ramesh Ingole');
  await page.getByLabel('Age in years').fill('42');
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('heading', { name: 'Ramesh Ingole' })).toBeVisible();
  await expect(page.getByText('Changes saved.')).toBeVisible();
  await expect(page.getByText('Unknown, temporary number')).toHaveCount(0);
});

test('EC-06: a newborn registered from the mother\'s record', async ({ page }) => {
  await openReception(page);
  await page.getByRole('searchbox', { name: 'Find a patient' }).fill('Vandana');
  await page.getByRole('button', { name: 'Open Vandana Gulhane' }).click();
  await page.getByRole('button', { name: 'Register her newborn' }).click();
  await expect(page.getByRole('radio', { name: 'Newborn baby' })).toBeChecked();
  await expect(page.getByText('Mother: Vandana Gulhane')).toBeVisible();
  await page.getByRole('radio', { name: 'Female' }).check();
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Baby of Vandana Gulhane' })).toBeVisible();
  await expect(page.locator('.facts')).toContainText("98000 22001 · Parent's");
  await expect(page.getByText('Newborn', { exact: true })).toBeVisible();
});

test('the registration form is accessible in Marathi', async ({ page }) => {
  await openReception(page);
  await page.getByLabel('Language').selectOption('mr');
  await page.getByRole('button', { name: 'नवीन रुग्ण नोंदवा' }).click();
  await expect(page.getByLabel('पूर्ण नाव')).toBeVisible();
  await page.getByLabel('मोबाइल नंबर (ऐच्छिक)').fill('9800011001');
  await expect(page.getByLabel('हा नंबर कोणाचा आहे?')).toBeVisible();
  await expectAccessible(page, 'registration form (Marathi)');
});

test('an admin merges a duplicate and can undo it; reception cannot', async ({ page }) => {
  await openReception(page, ADMIN);
  await expect(page.getByRole('button', { name: 'Register new patient' })).toHaveCount(0);
  await page.getByRole('searchbox', { name: 'Find a patient' }).fill('Aarav');
  await page.getByRole('button', { name: 'Open Aarav Gulhane' }).click();
  await page.getByText('Same person as another record?').click();
  await page.getByLabel('Find the other record').fill('Prakash');
  await page.getByRole('button', { name: 'Choose Prakash Gulhane' }).click();
  await page.getByLabel(/^Reason/).fill('test: same person');
  await page.getByRole('button', { name: 'Merge into the chosen record' }).click();
  await page.getByRole('button', { name: 'Yes, merge' }).click();
  await expect(page.getByText('Merged.')).toBeVisible();
  await expect(page.getByText('Merged into another record')).toBeVisible();
  await expectAccessible(page, 'merged record');
  await page.getByRole('button', { name: 'Undo the merge' }).click();
  await expect(page.getByText('Merge undone.')).toBeVisible();
});

// ------------------------------------------------------------------ DEV-023 guardians (EC-07)

test('EC-07: a child without a guardian is flagged; linking the father with consent gives app access', async ({ page }) => {
  const reg = await openReception(page);
  await page.getByRole('searchbox', { name: 'Find a patient' }).fill('Aarav');
  await expect(page.locator('.results li').filter({ hasText: 'Aarav Gulhane' })).toContainText('No guardian');
  await page.getByRole('button', { name: 'Open Aarav Gulhane' }).click();
  await expect(page.getByText('Child: a guardian decides')).toBeVisible();
  await expect(page.getByRole('note')).toContainText('No guardian is linked yet');
  const family = page.getByRole('region', { name: 'Family and guardians' });
  await expect(family).toContainText('No one linked yet.');

  await family.getByRole('button', { name: 'Link a family member or guardian' }).click();
  await family.getByRole('searchbox', { name: 'Find the person' }).fill('Prakash');
  await family.getByRole('button', { name: 'Choose Prakash Gulhane' }).click();
  await family.getByLabel("This person is the patient's").selectOption('FATHER');
  await expect(family.getByRole('checkbox', { name: /Guardian: may give consent/ })).toBeChecked();
  await family.getByRole('radio', { name: 'Signed the consent form' }).check();
  await expectAccessible(page, 'link a guardian');
  await family.getByRole('button', { name: 'Link', exact: true }).click();
  await expect(family.getByRole('alert')).toContainText("Tick that you saw the guardian's identity document");
  await family.getByLabel('I saw an identity document showing the guardian is an adult').check();
  await family.getByRole('button', { name: 'Link', exact: true }).click();

  await expect(page.getByText('Linked.')).toBeVisible();
  const row = page.getByRole('region', { name: 'Family and guardians' }).locator('li').filter({ hasText: 'Prakash Gulhane' });
  await expect(row).toContainText('Father');
  await expect(row).toContainText('Can use the app for them');
  await expect(page.getByRole('note')).toHaveCount(0);
  const post = reg.requests.find((r) => r.method() === 'POST' && r.url().endsWith('/api/patients/p-3/links'))!;
  expect(post.postDataJSON()).toEqual({ relatedPatientId: 'p-1', relation: 'FATHER', guardian: true, consentMethod: 'SIGNED_FORM', identityChecked: true });

  // the father's record shows the same link turned round
  await row.getByRole('button', { name: 'Open Prakash Gulhane' }).click();
  await expect(page.getByRole('heading', { name: 'Prakash Gulhane' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Family and guardians' })).toContainText('Aarav Gulhane · Guardian of this person');
  // an adult who decides for themselves cannot be given a guardian
  await page.getByRole('button', { name: 'Link a family member or guardian' }).click();
  await expect(page.getByRole('checkbox', { name: /Guardian: may give consent/ })).toHaveCount(0);
});

test('EC-07: registering a child asks for the guardian; consent recorded later; the link can end', async ({ page }) => {
  const reg = await openReception(page);
  await page.getByRole('button', { name: 'Register new patient' }).click();
  await page.getByLabel('Full name').fill('Siya Bhuyar');
  await page.getByRole('radio', { name: 'Female' }).check();
  await expect(page.getByRole('group', { name: 'Guardian' })).toHaveCount(0);
  await page.getByLabel('Date of birth').fill('2019-03-02');
  await page.getByLabel('Mobile number (optional)').fill('98001 00001');
  await page.getByLabel('Whose number is it?').selectOption('PARENT');
  const g = page.getByRole('group', { name: 'Guardian' });
  await expect(g).toBeVisible();
  await g.getByLabel("Guardian's name").fill('Rekha Bhuyar');
  await expect(g.getByLabel("This person is the patient's")).toHaveValue('MOTHER');
  await expectAccessible(page, 'registration with guardian');
  await page.getByRole('button', { name: 'Register', exact: true }).click();

  await expect(page.getByRole('heading', { name: 'Siya Bhuyar' })).toBeVisible();
  const body = reg.requests.find((r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/patients')!.postDataJSON();
  expect(body.guardian).toEqual({ name: 'Rekha Bhuyar', phone: '98001 00001', relation: 'MOTHER', guardian: true });

  const row = page.getByRole('region', { name: 'Family and guardians' }).locator('li').filter({ hasText: 'Rekha Bhuyar' });
  await expect(row).toContainText('Consent not recorded');
  await row.getByRole('button', { name: 'Record consent Rekha Bhuyar' }).click();
  await row.getByRole('radio', { name: 'Said yes in front of staff' }).check();
  await row.getByLabel('I saw an identity document showing the guardian is an adult').check();
  await row.getByRole('button', { name: 'Record consent', exact: true }).click();
  await expect(page.getByText('Consent recorded.')).toBeVisible();
  const again = page.getByRole('region', { name: 'Family and guardians' }).locator('li').filter({ hasText: 'Rekha Bhuyar' });
  await expect(again).toContainText('Can use the app for them');

  await again.getByRole('button', { name: 'End this link Rekha Bhuyar' }).click();
  await again.getByLabel(/^Why is it ending/).fill('test: guardian changed');
  await again.getByRole('button', { name: 'Yes, end it' }).click();
  await expect(page.getByText('Link ended.')).toBeVisible();
  await expect(page.getByRole('note')).toContainText('No guardian is linked yet');
});

test('EC-07: an adult who cannot decide needs a reason and then a guardian', async ({ page }) => {
  await openReception(page);
  await page.getByRole('searchbox', { name: 'Find a patient' }).fill('Vandana');
  await page.getByRole('button', { name: 'Open Vandana Gulhane' }).click();
  await page.getByRole('button', { name: 'Edit details' }).click();
  await page.getByRole('checkbox', { name: /Cannot decide for themselves/ }).check();
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('alert')).toContainText('Say why the patient cannot decide');
  await page.getByLabel(/^Why, and who assessed it/).fill('Stroke, unconscious since 10 Dec; Dr. Kale');
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByText('Changes saved.')).toBeVisible();
  await expect(page.locator('.pill').filter({ hasText: 'Cannot decide for themselves' })).toBeVisible();
  await expect(page.locator('.facts')).toContainText('Stroke, unconscious since 10 Dec');
  await expect(page.getByRole('note')).toContainText('No guardian is linked yet');
  await page.getByRole('button', { name: 'Link a family member or guardian' }).click();
  await expect(page.getByRole('checkbox', { name: /Guardian: may give consent/ })).toBeChecked();
});
