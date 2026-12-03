export type AuthStatus = 'unknown' | 'needs_login' | 'confirmed_by_user' | 'logged_out';
export type SessionStatus =
  | 'unknown'
  | 'needs_login'
  | 'active_confirmed_by_user'
  | 'expired'
  | 'removed';
export type IsolationMode = 'profile_identifier' | 'data_directory' | 'unsupported_shared';

export interface AccountGroup {
  id: string;
  name: string;
  color: string;
  created_at: number;
}

export interface AccountSummary {
  id: string;
  label: string;
  display_name: string;
  email_masked: string | null;
  group_id: string | null;
  group_name: string | null;
  auth_status: AuthStatus;
  session_status: SessionStatus;
  last_login_at: number | null;
  last_active_at: number | null;
  created_at: number;
  updated_at: number;
  is_active: boolean;
  profile_id: string;
}

export interface AccountDetails {
  summary: AccountSummary;
  email: string | null;
  notes: string | null;
  sensitive_locked: boolean;
  profile_dir_name: string;
  isolation_mode: IsolationMode;
}

export interface ActivityLog {
  id: string;
  account_id: string | null;
  event_type: string;
  message: string;
  created_at: number;
}

export interface AppSettings {
  active_account_id: string | null;
  auto_lock_minutes: number;
  session_timeout_minutes: number;
  theme: string;
}

export interface SecurityStatus {
  passphrase_set: boolean;
  unlocked: boolean;
  sensitive_fields_encrypted: boolean;
  database_encryption: string;
  stores_muse_passwords: boolean;
  imports_session_cookies: boolean;
}

export interface Bootstrap {
  accounts: AccountSummary[];
  groups: AccountGroup[];
  settings: AppSettings;
  logs: ActivityLog[];
  security: SecurityStatus;
  platform_isolation_mode: IsolationMode;
  muse_url: string;
}

export interface AddAccountInput {
  label: string;
  display_name: string | null;
  email: string | null;
  group_id: string | null;
  notes: string | null;
}

export interface ConnectionStatus {
  reachable: boolean;
  status: number | null;
  url: string;
  message: string;
}
