import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Activity,
  BadgeCheck,
  CheckCircle2,
  ExternalLink,
  FolderKanban,
  Info,
  LayoutDashboard,
  Lock,
  LogOut,
  Moon,
  Plus,
  RefreshCw,
  Search,
  Settings,
  ShieldCheck,
  Sun,
  Trash2,
  UserPlus,
  Users,
  X,
} from 'lucide-react';
import { api } from './api';
import type {
  AccountDetails,
  AccountSummary,
  Bootstrap,
  ConnectionStatus,
  SessionStatus,
} from './types';

type Page =
  | 'dashboard'
  | 'accounts'
  | 'add'
  | 'create'
  | 'details'
  | 'groups'
  | 'logs'
  | 'security'
  | 'settings'
  | 'about';

interface ConfirmState {
  title: string;
  message: string;
  confirmLabel: string;
  action: () => Promise<void>;
}

const navItems: Array<{ page: Page; label: string; icon: typeof LayoutDashboard }> = [
  { page: 'dashboard', label: 'Dashboard', icon: LayoutDashboard },
  { page: 'accounts', label: 'Accounts', icon: Users },
  { page: 'add', label: 'Add Account', icon: Plus },
  { page: 'create', label: 'Create Account', icon: UserPlus },
  { page: 'details', label: 'Account Details', icon: BadgeCheck },
  { page: 'groups', label: 'Account Groups', icon: FolderKanban },
  { page: 'logs', label: 'Activity Logs', icon: Activity },
  { page: 'security', label: 'Security Center', icon: ShieldCheck },
  { page: 'settings', label: 'Settings', icon: Settings },
  { page: 'about', label: 'About', icon: Info },
];

function formatDate(ts: number | null): string {
  if (!ts) return 'Belum ada';
  return new Date(ts * 1000).toLocaleString('id-ID', {
    dateStyle: 'medium',
    timeStyle: 'short',
  });
}

function sessionLabel(status: SessionStatus): string {
  switch (status) {
    case 'active_confirmed_by_user':
      return 'Aktif (dikonfirmasi pengguna)';
    case 'needs_login':
      return 'Perlu login';
    case 'expired':
      return 'Kedaluwarsa lokal';
    case 'removed':
      return 'Sesi dihapus';
    default:
      return 'Tidak diketahui';
  }
}

function authLabel(status: AccountSummary['auth_status']): string {
  switch (status) {
    case 'confirmed_by_user':
      return 'Login dikonfirmasi pengguna';
    case 'needs_login':
      return 'Belum login';
    case 'logged_out':
      return 'Logout';
    default:
      return 'Tidak diketahui';
  }
}

function isolationLabel(mode: Bootstrap['platform_isolation_mode']): string {
  switch (mode) {
    case 'profile_identifier':
      return 'Profile identifier webview';
    case 'data_directory':
      return 'Data directory per akun';
    default:
      return 'Tidak didukung di platform ini';
  }
}

function badgeClass(status: SessionStatus): string {
  if (status === 'active_confirmed_by_user') return 'bg-emerald-100 text-emerald-800 dark:bg-emerald-500/15 dark:text-emerald-200';
  if (status === 'expired' || status === 'removed') return 'bg-red-100 text-red-800 dark:bg-red-500/15 dark:text-red-200';
  return 'bg-amber-100 text-amber-800 dark:bg-amber-500/15 dark:text-amber-200';
}

export default function App() {
  const [data, setData] = useState<Bootstrap | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [toast, setToast] = useState<string | null>(null);
  const [page, setPage] = useState<Page>('dashboard');
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [details, setDetails] = useState<AccountDetails | null>(null);
  const [search, setSearch] = useState('');
  const [groupFilter, setGroupFilter] = useState('all');
  const [statusFilter, setStatusFilter] = useState<'all' | SessionStatus>('all');
  const [passphrase, setPassphrase] = useState('');
  const [confirmState, setConfirmState] = useState<ConfirmState | null>(null);
  const [connection, setConnection] = useState<ConnectionStatus | null>(null);
  const [exportText, setExportText] = useState('');
  const [accountForm, setAccountForm] = useState({ label: '', displayName: '', email: '', groupId: '', notes: '' });
  const [createForm, setCreateForm] = useState({ label: '', displayName: '', email: '' });
  const [groupForm, setGroupForm] = useState({ name: '', color: '#526FE5' });
  const [settingsForm, setSettingsForm] = useState({ autoLockMinutes: 15, sessionTimeoutMinutes: 0, theme: 'system' });
  const [editForm, setEditForm] = useState({ label: '', displayName: '', groupId: '', notes: '' });
  const lastActivity = useRef(Date.now());

  const showToast = useCallback((message: string) => {
    setToast(message);
    window.setTimeout(() => setToast(null), 4200);
  }, []);

  const load = useCallback(async () => {
    try {
      const next = await api.bootstrap();
      setData(next);
      setLoadError(null);
    } catch (error) {
      setLoadError(error instanceof Error ? error.message : String(error));
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    if (!data) return;
    setSettingsForm({
      autoLockMinutes: data.settings.auto_lock_minutes,
      sessionTimeoutMinutes: data.settings.session_timeout_minutes,
      theme: data.settings.theme,
    });
    if (!selectedId) {
      setSelectedId(data.settings.active_account_id ?? data.accounts[0]?.id ?? null);
    }
  }, [data, selectedId]);

  useEffect(() => {
    if (!data) return;
    const prefersDark = window.matchMedia('(prefers-color-scheme: dark)').matches;
    const dark = data.settings.theme === 'dark' || (data.settings.theme === 'system' && prefersDark);
    document.documentElement.classList.toggle('dark', dark);
  }, [data]);

  useEffect(() => {
    const mark = () => {
      lastActivity.current = Date.now();
    };
    window.addEventListener('mousemove', mark);
    window.addEventListener('keydown', mark);
    window.addEventListener('click', mark);
    return () => {
      window.removeEventListener('mousemove', mark);
      window.removeEventListener('keydown', mark);
      window.removeEventListener('click', mark);
    };
  }, []);

  useEffect(() => {
    if (!data?.security.unlocked) return;
    const timer = window.setInterval(async () => {
      const limit = data.settings.auto_lock_minutes * 60 * 1000;
      if (Date.now() - lastActivity.current > limit) {
        const next = await api.lockApp();
        setData(next);
        showToast('Aplikasi dikunci otomatis');
      }
    }, 10000);
    return () => window.clearInterval(timer);
  }, [data, showToast]);

  useEffect(() => {
    if (!data?.security.unlocked || !selectedId) return;
    api
      .accountDetails(selectedId)
      .then((next) => {
        setDetails(next);
        setEditForm({
          label: next.summary.label,
          displayName: next.summary.display_name,
          groupId: next.summary.group_id ?? '',
          notes: next.notes ?? '',
        });
      })
      .catch((error) => showToast(error instanceof Error ? error.message : String(error)));
  }, [data?.security.unlocked, selectedId, showToast]);

  const run = useCallback(
    async (action: () => Promise<Bootstrap>, success: string) => {
      setBusy(true);
      try {
        const next = await action();
        setData(next);
        showToast(success);
        return next;
      } catch (error) {
        showToast(error instanceof Error ? error.message : String(error));
        return null;
      } finally {
        setBusy(false);
      }
    },
    [showToast],
  );

  const activeAccount = useMemo(
    () => data?.accounts.find((account) => account.is_active) ?? null,
    [data],
  );

  const filteredAccounts = useMemo(() => {
    if (!data) return [];
    return data.accounts.filter((account) => {
      if (groupFilter !== 'all' && account.group_id !== groupFilter) return false;
      if (statusFilter !== 'all' && account.session_status !== statusFilter) return false;
      const needle = search.trim().toLowerCase();
      if (!needle) return true;
      return `${account.label} ${account.display_name} ${account.email_masked ?? ''} ${account.group_name ?? ''}`
        .toLowerCase()
        .includes(needle);
    });
  }, [data, groupFilter, search, statusFilter]);

  if (!data && !loadError) {
    return (
      <div className="min-h-screen bg-appbg p-8 dark:bg-darkbg">
        <div className="mx-auto max-w-5xl animate-pulse space-y-4">
          <div className="h-10 w-72 rounded-xl bg-slate-200 dark:bg-slate-700" />
          <div className="grid gap-4 md:grid-cols-3">
            <div className="h-36 rounded-2xl bg-white dark:bg-darksurface" />
            <div className="h-36 rounded-2xl bg-white dark:bg-darksurface" />
            <div className="h-36 rounded-2xl bg-white dark:bg-darksurface" />
          </div>
          <div className="h-64 rounded-2xl bg-white dark:bg-darksurface" />
        </div>
      </div>
    );
  }

  if (!data) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-appbg p-6 dark:bg-darkbg">
        <div className="max-w-lg rounded-2xl bg-white p-6 shadow-soft dark:bg-darksurface dark:text-slate-100">
          <h1 className="text-xl font-semibold">Backend Tauri tidak tersedia</h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            Jalankan aplikasi lewat Tauri desktop, bukan preview browser biasa. Error: {loadError}
          </p>
          <button className="mt-4 rounded-xl bg-primary px-4 py-2 text-white" onClick={() => void load()}>
            Coba lagi
          </button>
        </div>
      </div>
    );
  }

  if (!data.security.passphrase_set || !data.security.unlocked) {
    const isSetup = !data.security.passphrase_set;
    return (
      <div className="flex min-h-screen items-center justify-center bg-appbg p-6 text-ink dark:bg-darkbg dark:text-slate-100">
        <form
          className="w-full max-w-md rounded-3xl bg-white p-6 shadow-soft dark:bg-darksurface"
          onSubmit={async (event) => {
            event.preventDefault();
            await run(
              () => (isSetup ? api.setupPassphrase(passphrase) : api.unlock(passphrase)),
              isSetup ? 'Passphrase dibuat' : 'Vault dibuka',
            );
            setPassphrase('');
          }}
        >
          <div className="flex items-center gap-3">
            <div className="rounded-2xl bg-primary p-3 text-white">
              <Lock size={22} />
            </div>
            <div>
              <h1 className="text-xl font-semibold">Muse Account Manager</h1>
              <p className="text-sm text-slate-500 dark:text-slate-300">
                {isSetup ? 'Buat passphrase aplikasi' : 'Masukkan passphrase aplikasi'}
              </p>
            </div>
          </div>
          <p className="mt-4 text-sm text-slate-600 dark:text-slate-300">
            Passphrase ini hanya mengenkripsi data sensitif lokal seperti email lengkap dan catatan.
            Aplikasi tidak menyimpan password Muse dan tidak mengimpor cookie sesi.
          </p>
          <input
            className="mt-4 w-full rounded-xl border border-slate-200 bg-white px-3 py-2 dark:border-slate-700 dark:bg-slate-900"
            type="password"
            value={passphrase}
            onChange={(event) => setPassphrase(event.target.value)}
            placeholder="Minimal 8 karakter"
            required
          />
          <button className="mt-4 w-full rounded-xl bg-primary px-4 py-2 font-medium text-white disabled:opacity-60" disabled={busy}>
            {isSetup ? 'Buat passphrase' : 'Buka vault'}
          </button>
        </form>
        {toast && <div className="fixed bottom-4 right-4 rounded-xl bg-slate-900 px-4 py-3 text-white shadow-soft">{toast}</div>}
      </div>
    );
  }

  const stats = {
    total: data.accounts.length,
    active: data.accounts.filter((a) => a.session_status === 'active_confirmed_by_user').length,
    needsLogin: data.accounts.filter((a) => a.session_status === 'needs_login').length,
    groups: data.groups.length,
  };

  const openAccount = async (account: AccountSummary) => {
    setSelectedId(account.id);
    await run(() => api.openAccountWindow(account.id), `Jendela Muse resmi dibuka untuk ${account.label}`);
  };

  const confirm = (state: ConfirmState) => setConfirmState(state);

  const accountActions = (account: AccountSummary) => (
    <div className="flex flex-wrap gap-2">
      <button className="rounded-lg bg-primary px-3 py-1.5 text-sm text-white" onClick={() => void openAccount(account)}>
        <ExternalLink className="mr-1 inline" size={15} /> Buka Muse
      </button>
      <button className="rounded-lg bg-slate-100 px-3 py-1.5 text-sm dark:bg-slate-800" onClick={() => void run(() => api.setActiveAccount(account.id), 'Akun aktif diganti')}>
        Jadikan aktif
      </button>
      <button className="rounded-lg bg-emerald-100 px-3 py-1.5 text-sm text-emerald-800 dark:bg-emerald-500/15 dark:text-emerald-200" onClick={() => void run(() => api.markLoginConfirmed(account.id), 'Login ditandai terkonfirmasi')}>
        <CheckCircle2 className="mr-1 inline" size={15} /> Sudah login
      </button>
      <button className="rounded-lg bg-slate-100 px-3 py-1.5 text-sm dark:bg-slate-800" onClick={() => { setSelectedId(account.id); setPage('details'); }}>
        Detail
      </button>
    </div>
  );

  const accountCard = (account: AccountSummary) => (
    <article key={account.id} className="rounded-2xl bg-white p-4 shadow-soft dark:bg-darksurface">
      <div className="flex items-start justify-between gap-3">
        <div>
          <h3 className="font-semibold">{account.label}</h3>
          <p className="text-sm text-slate-500 dark:text-slate-300">{account.display_name || 'Tanpa nama tampilan'}</p>
          <p className="text-sm text-slate-500 dark:text-slate-300">{account.email_masked ?? 'Email tidak disimpan'}</p>
        </div>
        {account.is_active && <span className="rounded-full bg-primary px-2 py-1 text-xs text-white">Aktif</span>}
      </div>
      <div className="mt-3 flex flex-wrap gap-2 text-xs">
        <span className={`rounded-full px-2 py-1 ${badgeClass(account.session_status)}`}>{sessionLabel(account.session_status)}</span>
        <span className="rounded-full bg-slate-100 px-2 py-1 dark:bg-slate-800">{authLabel(account.auth_status)}</span>
        {account.group_name && <span className="rounded-full bg-slate-100 px-2 py-1 dark:bg-slate-800">{account.group_name}</span>}
      </div>
      <p className="mt-3 text-xs text-slate-500 dark:text-slate-300">Terakhir aktif: {formatDate(account.last_active_at)}</p>
      <div className="mt-3">{accountActions(account)}</div>
    </article>
  );

  return (
    <div className="min-h-screen bg-appbg text-ink dark:bg-darkbg dark:text-slate-100">
      <div className="flex min-h-screen">
        <aside className="hidden w-72 shrink-0 border-r border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-darksurface md:block">
          <div className="flex items-center gap-3 px-2 py-3">
            <div className="rounded-2xl bg-primary p-2 text-white"><Users size={20} /></div>
            <div>
              <p className="font-semibold">Muse Account Manager</p>
              <p className="text-xs text-slate-500 dark:text-slate-300">Profil lokal terisolasi</p>
            </div>
          </div>
          <nav className="mt-4 space-y-1">
            {navItems.map((item) => {
              const Icon = item.icon;
              return (
                <button
                  key={item.page}
                  className={`flex w-full items-center gap-3 rounded-xl px-3 py-2 text-left text-sm ${page === item.page ? 'bg-primary text-white' : 'hover:bg-slate-100 dark:hover:bg-slate-800'}`}
                  onClick={() => setPage(item.page)}
                >
                  <Icon size={17} /> {item.label}
                </button>
              );
            })}
          </nav>
          <div className="mt-6 rounded-2xl bg-slate-50 p-3 text-xs dark:bg-slate-900">
            <p className="font-medium">Akun aktif</p>
            <p className="mt-1 text-slate-500 dark:text-slate-300">{activeAccount ? activeAccount.label : 'Belum dipilih'}</p>
            <p className="mt-2 text-slate-500 dark:text-slate-300">Isolasi: {isolationLabel(data.platform_isolation_mode)}</p>
          </div>
        </aside>

        <main className="min-w-0 flex-1 p-4 md:p-6">
          <header className="mb-5 flex flex-wrap items-center justify-between gap-3">
            <div>
              <h1 className="text-2xl font-semibold">{navItems.find((item) => item.page === page)?.label}</h1>
              <p className="text-sm text-slate-500 dark:text-slate-300">
                Login tetap dilakukan di halaman resmi Muse. Status login hanya ditandai setelah kamu konfirmasi manual.
              </p>
            </div>
            <div className="flex gap-2">
              <button className="rounded-xl bg-white px-3 py-2 shadow-soft dark:bg-darksurface" onClick={() => void run(() => api.lockApp(), 'Aplikasi dikunci')}>
                <Lock className="mr-1 inline" size={16} /> Kunci
              </button>
              <button className="rounded-xl bg-white px-3 py-2 shadow-soft dark:bg-darksurface" onClick={() => void load()}>
                <RefreshCw className="mr-1 inline" size={16} /> Muat ulang
              </button>
            </div>
          </header>

          <div className="mb-4 flex gap-2 overflow-x-auto md:hidden">
            {navItems.map((item) => (
              <button key={item.page} className={`whitespace-nowrap rounded-full px-3 py-2 text-sm ${page === item.page ? 'bg-primary text-white' : 'bg-white dark:bg-darksurface'}`} onClick={() => setPage(item.page)}>
                {item.label}
              </button>
            ))}
          </div>

          {page === 'dashboard' && (
            <section className="space-y-5">
              <div className="grid gap-4 md:grid-cols-4">
                {[
                  ['Total akun', stats.total],
                  ['Sesi terkonfirmasi', stats.active],
                  ['Perlu login', stats.needsLogin],
                  ['Grup', stats.groups],
                ].map(([label, value]) => (
                  <div key={label} className="rounded-2xl bg-white p-4 shadow-soft dark:bg-darksurface">
                    <p className="text-sm text-slate-500 dark:text-slate-300">{label}</p>
                    <p className="mt-1 text-3xl font-semibold">{value}</p>
                  </div>
                ))}
              </div>
              <div className="rounded-2xl bg-white p-4 shadow-soft dark:bg-darksurface">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h2 className="font-semibold">Koneksi ke muse.ai</h2>
                    <p className="text-sm text-slate-500 dark:text-slate-300">Cek ini hanya membuktikan situs merespons, bukan akun tertentu sudah login.</p>
                  </div>
                  <button className="rounded-xl bg-primary px-4 py-2 text-white" onClick={async () => setConnection(await api.checkConnection())}>
                    Cek koneksi
                  </button>
                </div>
                {connection && <p className="mt-3 text-sm">{connection.reachable ? 'Terhubung' : 'Tidak terhubung'} {connection.status ? `(${connection.status})` : ''} — {connection.message}</p>}
              </div>
              {data.accounts.length === 0 ? (
                <div className="rounded-2xl bg-white p-8 text-center shadow-soft dark:bg-darksurface">
                  <p className="font-medium">Belum ada akun</p>
                  <p className="mt-1 text-sm text-slate-500 dark:text-slate-300">Tambahkan profil lokal, lalu login lewat jendela resmi Muse.</p>
                  <button className="mt-4 rounded-xl bg-primary px-4 py-2 text-white" onClick={() => setPage('add')}>Tambah akun</button>
                </div>
              ) : (
                <div className="grid gap-4 lg:grid-cols-2">{data.accounts.map(accountCard)}</div>
              )}
            </section>
          )}

          {page === 'accounts' && (
            <section className="space-y-4">
              <div className="flex flex-wrap gap-3 rounded-2xl bg-white p-4 shadow-soft dark:bg-darksurface">
                <label className="flex min-w-64 flex-1 items-center gap-2 rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700">
                  <Search size={16} />
                  <input className="w-full bg-transparent outline-none" placeholder="Cari label, nama, email tersamar, grup" value={search} onChange={(e) => setSearch(e.target.value)} />
                </label>
                <select className="rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={groupFilter} onChange={(e) => setGroupFilter(e.target.value)}>
                  <option value="all">Semua grup</option>
                  {data.groups.map((group) => <option key={group.id} value={group.id}>{group.name}</option>)}
                </select>
                <select className="rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={statusFilter} onChange={(e) => setStatusFilter(e.target.value as 'all' | SessionStatus)}>
                  <option value="all">Semua status</option>
                  <option value="active_confirmed_by_user">Aktif terkonfirmasi</option>
                  <option value="needs_login">Perlu login</option>
                  <option value="expired">Kedaluwarsa lokal</option>
                  <option value="removed">Sesi dihapus</option>
                </select>
              </div>
              {filteredAccounts.length === 0 ? (
                <div className="rounded-2xl bg-white p-8 text-center shadow-soft dark:bg-darksurface">Tidak ada akun yang cocok.</div>
              ) : (
                <div className="grid gap-4 lg:grid-cols-2">{filteredAccounts.map(accountCard)}</div>
              )}
            </section>
          )}

          {page === 'add' && (
            <form
              className="max-w-2xl space-y-4 rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface"
              onSubmit={async (event) => {
                event.preventDefault();
                const next = await run(
                  () => api.addAccount({
                    label: accountForm.label,
                    display_name: accountForm.displayName || null,
                    email: accountForm.email || null,
                    group_id: accountForm.groupId || null,
                    notes: accountForm.notes || null,
                  }),
                  'Akun ditambahkan',
                );
                if (next) {
                  setAccountForm({ label: '', displayName: '', email: '', groupId: '', notes: '' });
                  setPage('accounts');
                }
              }}
            >
              <p className="text-sm text-slate-500 dark:text-slate-300">Form ini hanya membuat profil lokal. Password Muse tidak diminta dan tidak disimpan.</p>
              <input className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" placeholder="Label akun, contoh: Utama" value={accountForm.label} onChange={(e) => setAccountForm({ ...accountForm, label: e.target.value })} required />
              <input className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" placeholder="Nama tampilan (opsional)" value={accountForm.displayName} onChange={(e) => setAccountForm({ ...accountForm, displayName: e.target.value })} />
              <input className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" placeholder="Email identifier (opsional, dienkripsi)" value={accountForm.email} onChange={(e) => setAccountForm({ ...accountForm, email: e.target.value })} />
              <select className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={accountForm.groupId} onChange={(e) => setAccountForm({ ...accountForm, groupId: e.target.value })}>
                <option value="">Tanpa grup</option>
                {data.groups.map((group) => <option key={group.id} value={group.id}>{group.name}</option>)}
              </select>
              <textarea className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" placeholder="Catatan terenkripsi (opsional)" value={accountForm.notes} onChange={(e) => setAccountForm({ ...accountForm, notes: e.target.value })} />
              <button className="rounded-xl bg-primary px-4 py-2 text-white disabled:opacity-60" disabled={busy}>Tambah akun</button>
            </form>
          )}

          {page === 'create' && (
            <form
              className="max-w-2xl space-y-4 rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface"
              onSubmit={async (event) => {
                event.preventDefault();
                const before = new Set(data.accounts.map((a) => a.id));
                const next = await run(
                  () => api.addAccount({
                    label: createForm.label,
                    display_name: createForm.displayName || null,
                    email: createForm.email || null,
                    group_id: null,
                    notes: null,
                  }),
                  'Profil lokal dibuat',
                );
                const created = next?.accounts.find((a) => !before.has(a.id));
                if (created) {
                  await run(() => api.openAccountWindow(created.id), 'Halaman resmi Muse dibuka di profil baru');
                  setSelectedId(created.id);
                  setPage('details');
                }
              }}
            >
              <p className="text-sm text-slate-500 dark:text-slate-300">
                Aplikasi akan membuat profil lokal lalu membuka muse.ai. Pendaftaran, CAPTCHA, OTP, dan verifikasi tetap kamu selesaikan sendiri di halaman resmi.
              </p>
              <input className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" placeholder="Label profil baru" value={createForm.label} onChange={(e) => setCreateForm({ ...createForm, label: e.target.value })} required />
              <input className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" placeholder="Nama tampilan (opsional)" value={createForm.displayName} onChange={(e) => setCreateForm({ ...createForm, displayName: e.target.value })} />
              <input className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" placeholder="Email identifier (opsional)" value={createForm.email} onChange={(e) => setCreateForm({ ...createForm, email: e.target.value })} />
              <button className="rounded-xl bg-primary px-4 py-2 text-white disabled:opacity-60" disabled={busy}>Buat profil dan buka Muse resmi</button>
            </form>
          )}

          {page === 'details' && (
            <section className="space-y-4">
              <select className="w-full max-w-xl rounded-xl border border-slate-200 bg-white px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={selectedId ?? ''} onChange={(e) => setSelectedId(e.target.value)}>
                <option value="">Pilih akun</option>
                {data.accounts.map((account) => <option key={account.id} value={account.id}>{account.label}</option>)}
              </select>
              {!details ? (
                <div className="rounded-2xl bg-white p-8 text-center shadow-soft dark:bg-darksurface">Pilih akun untuk melihat detail.</div>
              ) : (
                <div className="grid gap-4 lg:grid-cols-[1fr_360px]">
                  <form
                    className="space-y-3 rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface"
                    onSubmit={async (event) => {
                      event.preventDefault();
                      setBusy(true);
                      try {
                        await api.updateAccountLabel(details.summary.id, editForm.label, editForm.displayName);
                        await api.setAccountGroup(details.summary.id, editForm.groupId || null);
                        const next = await api.updateAccountNotes(details.summary.id, editForm.notes || null);
                        setData(next);
                        setDetails(await api.accountDetails(details.summary.id));
                        showToast('Detail akun disimpan');
                      } catch (error) {
                        showToast(error instanceof Error ? error.message : String(error));
                      } finally {
                        setBusy(false);
                      }
                    }}
                  >
                    <input className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={editForm.label} onChange={(e) => setEditForm({ ...editForm, label: e.target.value })} />
                    <input className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={editForm.displayName} onChange={(e) => setEditForm({ ...editForm, displayName: e.target.value })} placeholder="Nama tampilan" />
                    <select className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={editForm.groupId} onChange={(e) => setEditForm({ ...editForm, groupId: e.target.value })}>
                      <option value="">Tanpa grup</option>
                      {data.groups.map((group) => <option key={group.id} value={group.id}>{group.name}</option>)}
                    </select>
                    <textarea className="w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={editForm.notes} onChange={(e) => setEditForm({ ...editForm, notes: e.target.value })} placeholder="Catatan terenkripsi" />
                    <button className="rounded-xl bg-primary px-4 py-2 text-white disabled:opacity-60" disabled={busy}>Simpan detail</button>
                  </form>
                  <div className="space-y-3 rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface">
                    <p><span className="text-slate-500">Email:</span> {details.email ?? details.summary.email_masked ?? 'Tidak disimpan'}</p>
                    <p><span className="text-slate-500">Status sesi:</span> {sessionLabel(details.summary.session_status)}</p>
                    <p><span className="text-slate-500">Login terakhir:</span> {formatDate(details.summary.last_login_at)}</p>
                    <p><span className="text-slate-500">Profil:</span> {details.profile_dir_name}</p>
                    <p><span className="text-slate-500">Isolasi:</span> {isolationLabel(details.isolation_mode)}</p>
                    <div className="flex flex-wrap gap-2 pt-2">
                      <button className="rounded-lg bg-primary px-3 py-2 text-sm text-white" onClick={() => void openAccount(details.summary)}>Buka Muse</button>
                      <button className="rounded-lg bg-slate-100 px-3 py-2 text-sm dark:bg-slate-800" onClick={() => void run(() => api.markLoggedOut(details.summary.id), 'Akun ditandai logout')}>
                        <LogOut className="mr-1 inline" size={15} /> Logout lokal
                      </button>
                      <button className="rounded-lg bg-red-100 px-3 py-2 text-sm text-red-800 dark:bg-red-500/15 dark:text-red-200" onClick={() => confirm({
                        title: 'Hapus sesi akun?',
                        message: 'Profil webview akun ini akan dihapus dari perangkat. Metadata akun tetap ada.',
                        confirmLabel: 'Hapus sesi',
                        action: async () => { await run(() => api.removeSession(details.summary.id), 'Sesi dihapus'); },
                      })}>Hapus sesi</button>
                      <button className="rounded-lg bg-red-600 px-3 py-2 text-sm text-white" onClick={() => confirm({
                        title: 'Hapus akun?',
                        message: 'Metadata akun dan profil webview-nya akan dihapus dari aplikasi ini.',
                        confirmLabel: 'Hapus akun',
                        action: async () => { await run(() => api.deleteAccount(details.summary.id), 'Akun dihapus'); setDetails(null); },
                      })}><Trash2 className="mr-1 inline" size={15} /> Hapus akun</button>
                    </div>
                  </div>
                </div>
              )}
            </section>
          )}

          {page === 'groups' && (
            <section className="space-y-4">
              <form className="flex flex-wrap gap-3 rounded-2xl bg-white p-4 shadow-soft dark:bg-darksurface" onSubmit={async (event) => {
                event.preventDefault();
                await run(() => api.createGroup(groupForm.name, groupForm.color), 'Grup dibuat');
                setGroupForm({ name: '', color: '#526FE5' });
              }}>
                <input className="min-w-64 flex-1 rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" placeholder="Nama grup" value={groupForm.name} onChange={(e) => setGroupForm({ ...groupForm, name: e.target.value })} required />
                <input className="h-11 w-16 rounded-xl border border-slate-200 px-2 dark:border-slate-700 dark:bg-slate-900" type="color" value={groupForm.color} onChange={(e) => setGroupForm({ ...groupForm, color: e.target.value })} />
                <button className="rounded-xl bg-primary px-4 py-2 text-white">Buat grup</button>
              </form>
              <div className="grid gap-4 md:grid-cols-2">
                {data.groups.map((group) => (
                  <div key={group.id} className="flex items-center justify-between rounded-2xl bg-white p-4 shadow-soft dark:bg-darksurface">
                    <div className="flex items-center gap-3">
                      <span className="h-4 w-4 rounded-full" style={{ background: group.color }} />
                      <div>
                        <p className="font-medium">{group.name}</p>
                        <p className="text-xs text-slate-500">{data.accounts.filter((a) => a.group_id === group.id).length} akun</p>
                      </div>
                    </div>
                    <button className="rounded-lg bg-red-100 px-3 py-2 text-sm text-red-800 dark:bg-red-500/15 dark:text-red-200" onClick={() => confirm({
                      title: 'Hapus grup?',
                      message: 'Akun di grup ini tidak dihapus, hanya dilepas dari grup.',
                      confirmLabel: 'Hapus grup',
                      action: async () => { await run(() => api.deleteGroup(group.id), 'Grup dihapus'); },
                    })}>Hapus</button>
                  </div>
                ))}
              </div>
            </section>
          )}

          {page === 'logs' && (
            <section className="rounded-2xl bg-white p-4 shadow-soft dark:bg-darksurface">
              {data.logs.length === 0 ? <p>Belum ada log.</p> : data.logs.map((log) => (
                <div key={log.id} className="border-b border-slate-100 py-3 last:border-0 dark:border-slate-800">
                  <p className="text-sm font-medium">{log.message}</p>
                  <p className="text-xs text-slate-500">{log.event_type} • {formatDate(log.created_at)}</p>
                </div>
              ))}
            </section>
          )}

          {page === 'security' && (
            <section className="space-y-4">
              <div className="grid gap-4 md:grid-cols-2">
                <div className="rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface">
                  <h2 className="font-semibold">Status keamanan</h2>
                  <ul className="mt-3 space-y-2 text-sm">
                    <li>Passphrase: {data.security.passphrase_set ? 'Sudah dibuat' : 'Belum dibuat'}</li>
                    <li>Vault: {data.security.unlocked ? 'Terbuka' : 'Terkunci'}</li>
                    <li>Field sensitif terenkripsi: {data.security.sensitive_fields_encrypted ? 'Ya' : 'Tidak'}</li>
                    <li>Database: {data.security.database_encryption}</li>
                    <li>Menyimpan password Muse: {data.security.stores_muse_passwords ? 'Ya' : 'Tidak'}</li>
                    <li>Impor cookie sesi: {data.security.imports_session_cookies ? 'Ya' : 'Tidak'}</li>
                  </ul>
                  <button className="mt-4 rounded-xl bg-primary px-4 py-2 text-white" onClick={() => void run(() => api.lockApp(), 'Aplikasi dikunci')}>Kunci sekarang</button>
                </div>
                <div className="rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface">
                  <h2 className="font-semibold">Ekspor metadata tersamar</h2>
                  <p className="mt-2 text-sm text-slate-500 dark:text-slate-300">Ekspor tidak berisi password, cookie, token, email lengkap, atau catatan.</p>
                  <button className="mt-4 rounded-xl bg-primary px-4 py-2 text-white" onClick={async () => setExportText(await api.exportMetadata())}>Buat ekspor</button>
                  {exportText && (
                    <>
                      <textarea className="mt-3 h-48 w-full rounded-xl border border-slate-200 p-3 text-xs dark:border-slate-700 dark:bg-slate-900" value={exportText} readOnly />
                      <button className="mt-2 rounded-lg bg-slate-100 px-3 py-2 text-sm dark:bg-slate-800" onClick={() => void navigator.clipboard.writeText(exportText)}>Salin ekspor</button>
                    </>
                  )}
                </div>
              </div>
            </section>
          )}

          {page === 'settings' && (
            <form className="max-w-2xl space-y-4 rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface" onSubmit={async (event) => {
              event.preventDefault();
              await run(() => api.updateSettings(settingsForm.autoLockMinutes, settingsForm.sessionTimeoutMinutes, settingsForm.theme), 'Pengaturan disimpan');
            }}>
              <label className="block text-sm">Auto-lock aplikasi (menit)
                <input className="mt-1 w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" type="number" min={1} max={240} value={settingsForm.autoLockMinutes} onChange={(e) => setSettingsForm({ ...settingsForm, autoLockMinutes: Number(e.target.value) })} />
              </label>
              <label className="block text-sm">Timeout status sesi lokal (menit, 0 = nonaktif)
                <input className="mt-1 w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" type="number" min={0} max={10080} value={settingsForm.sessionTimeoutMinutes} onChange={(e) => setSettingsForm({ ...settingsForm, sessionTimeoutMinutes: Number(e.target.value) })} />
              </label>
              <label className="block text-sm">Tema
                <select className="mt-1 w-full rounded-xl border border-slate-200 px-3 py-2 dark:border-slate-700 dark:bg-slate-900" value={settingsForm.theme} onChange={(e) => setSettingsForm({ ...settingsForm, theme: e.target.value })}>
                  <option value="system">Ikuti sistem</option>
                  <option value="light">Terang</option>
                  <option value="dark">Gelap</option>
                </select>
              </label>
              <div className="flex items-center gap-2 text-sm text-slate-500"><Sun size={16} /> Light mode dan <Moon size={16} /> dark mode didukung.</div>
              <button className="rounded-xl bg-primary px-4 py-2 text-white">Simpan pengaturan</button>
            </form>
          )}

          {page === 'about' && (
            <section className="max-w-3xl space-y-4 rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface">
              <h2 className="text-lg font-semibold">Tentang Muse Account Manager</h2>
              <p className="text-sm leading-6 text-slate-600 dark:text-slate-300">
                Aplikasi ini mengelola profil lokal untuk membuka Muse resmi di webview terisolasi per akun.
                Dokumentasi Muse yang tersedia tidak menunjukkan API publik untuk multi-account/session management,
                jadi aplikasi tidak mengarang API, tidak scraping endpoint privat, tidak mengimpor cookie, dan tidak menyimpan password Muse.
              </p>
              <p className="text-sm leading-6 text-slate-600 dark:text-slate-300">
                Windows dan macOS memakai profile identifier Tauri. Linux memakai data directory terpisah per akun.
                Android tidak diaktifkan untuk isolasi sesi pada versi ini karena webview profile isolation tidak didukung dengan cara yang sama.
              </p>
              <p className="text-sm leading-6 text-slate-600 dark:text-slate-300">
                Status “aktif” berarti kamu menandai sendiri bahwa login di jendela resmi sudah selesai. Aplikasi tidak dapat membuktikan status login Muse tanpa API resmi.
              </p>
            </section>
          )}
        </main>
      </div>

      {confirmState && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/50 p-4">
          <div className="w-full max-w-md rounded-2xl bg-white p-5 shadow-soft dark:bg-darksurface">
            <div className="flex items-start justify-between gap-3">
              <h2 className="font-semibold">{confirmState.title}</h2>
              <button onClick={() => setConfirmState(null)}><X size={18} /></button>
            </div>
            <p className="mt-2 text-sm text-slate-500 dark:text-slate-300">{confirmState.message}</p>
            <div className="mt-4 flex justify-end gap-2">
              <button className="rounded-xl bg-slate-100 px-4 py-2 dark:bg-slate-800" onClick={() => setConfirmState(null)}>Batal</button>
              <button className="rounded-xl bg-red-600 px-4 py-2 text-white" onClick={async () => { const action = confirmState.action; setConfirmState(null); await action(); }}>
                {confirmState.confirmLabel}
              </button>
            </div>
          </div>
        </div>
      )}

      {toast && <div className="fixed bottom-4 right-4 z-50 rounded-xl bg-slate-900 px-4 py-3 text-white shadow-soft">{toast}</div>}
      {busy && <div className="fixed left-4 top-4 z-50 rounded-full bg-primary px-3 py-1 text-sm text-white">Memproses…</div>}
    </div>
  );
}
