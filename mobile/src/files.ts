// DEV-090: a prescription PDF or a lab report is downloaded with the access token into the app's cache, then handed
// to the phone's share sheet, where the patient opens it in a PDF viewer or sends it on WhatsApp. Nothing is kept
// in shared storage; the cache file is replaced on the next download of the same document.
import { Directory, File, Paths } from 'expo-file-system';
import * as Sharing from 'expo-sharing';
import { accessToken } from './api/client';
import { config } from './config';

export async function openDocument(path: string, name: string, mimeType: string): Promise<void> {
  const token = await accessToken();
  const dir = new Directory(Paths.cache, 'documents');
  if (!dir.exists) dir.create({ intermediates: true });
  const target = new File(dir, name);
  if (target.exists) target.delete();
  const file = await File.downloadFileAsync(config.apiUrl + path, target, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
  if (!(await Sharing.isAvailableAsync())) throw new Error('sharing-unavailable');
  await Sharing.shareAsync(file.uri, { mimeType, dialogTitle: name, UTI: mimeType === 'application/pdf' ? 'com.adobe.pdf' : undefined });
}
