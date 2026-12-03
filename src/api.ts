import { invoke } from '@tauri-apps/api/core';
import type { AccountDetails, AddAccountInput, Bootstrap, ConnectionStatus } from './types';

export const api = {
  bootstrap: () => invoke<Bootstrap>('bootstrap'),
  setupPassphrase: (passphrase: string) => invoke<Bootstrap>('setup_passphrase', { passphrase }),
  unlock: (passphrase: string) => invoke<Bootstrap>('unlock', { passphrase }),
  lockApp: () => invoke<Bootstrap>('lock_app'),
  addAccount: (input: AddAccountInput) => invoke<Bootstrap>('add_account', { input }),
  updateAccountLabel: (accountId: string, label: string, displayName: string) =>
    invoke<Bootstrap>('update_account_label', {
      input: { account_id: accountId, label, display_name: displayName },
    }),
  setAccountGroup: (accountId: string, groupId: string | null) =>
    invoke<Bootstrap>('set_account_group', {
      input: { account_id: accountId, group_id: groupId },
    }),
  updateAccountNotes: (accountId: string, notes: string | null) =>
    invoke<Bootstrap>('update_account_notes', {
      input: { account_id: accountId, notes },
    }),
  setActiveAccount: (accountId: string) =>
    invoke<Bootstrap>('set_active_account', { accountId }),
  createGroup: (name: string, color: string) =>
    invoke<Bootstrap>('create_group', { input: { name, color } }),
  deleteGroup: (groupId: string) => invoke<Bootstrap>('delete_group', { groupId }),
  accountDetails: (accountId: string) =>
    invoke<AccountDetails>('account_details', { accountId }),
  openAccountWindow: (accountId: string) =>
    invoke<Bootstrap>('open_account_window', { accountId }),
  markLoginConfirmed: (accountId: string) =>
    invoke<Bootstrap>('mark_login_confirmed', { accountId }),
  markLoggedOut: (accountId: string) => invoke<Bootstrap>('mark_logged_out', { accountId }),
  removeSession: (accountId: string) => invoke<Bootstrap>('remove_session', { accountId }),
  deleteAccount: (accountId: string) => invoke<Bootstrap>('delete_account', { accountId }),
  updateSettings: (autoLockMinutes: number, sessionTimeoutMinutes: number, theme: string) =>
    invoke<Bootstrap>('update_settings', {
      input: {
        auto_lock_minutes: autoLockMinutes,
        session_timeout_minutes: sessionTimeoutMinutes,
        theme,
      },
    }),
  exportMetadata: () => invoke<string>('export_metadata'),
  checkConnection: () => invoke<ConnectionStatus>('check_connection'),
};
