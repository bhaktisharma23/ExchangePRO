import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { Check, LogOut } from 'lucide-react';
import { Panel } from '@/components/ui/Panel';
import { KeyValueList } from '@/components/ui/KeyValueList';
import { TextField } from '@/components/ui/TextField';
import { Button } from '@/components/ui/Button';
import { FormAlert } from '@/components/ui/FormAlert';
import { Segmented } from '@/components/ui/Segmented';
import { useLogout, useUpdateProfile } from '@/hooks/useAuthActions';
import { useAuthStore } from '@/stores/authStore';
import { usePreferences } from '@/stores/preferencesStore';
import { formatDateTimeIst } from '@/utils/format';
import { validateDisplayName } from '@/utils/validation';
import { describeError } from '@/utils/apiErrors';

/** Profile (saved on the server), trading preferences (this browser) and session. */
export function SettingsPage() {
  const user = useAuthStore((s) => s.user);
  if (!user) return null;
  return (
    <div className="mx-auto max-w-4xl space-y-4">
      <h1 className="text-base font-semibold">Settings</h1>
      <div className="grid gap-4 md:grid-cols-2">
        <ProfilePanel key={user.id} />
        <div className="space-y-4">
          <PreferencesPanel />
          <SessionPanel />
        </div>
      </div>
    </div>
  );
}

function ProfilePanel() {
  const user = useAuthStore((s) => s.user)!;
  const update = useUpdateProfile();
  const [displayName, setDisplayName] = useState(user.displayName);
  const [fieldError, setFieldError] = useState<string>();
  const unchanged = displayName.trim() === user.displayName;

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const error = validateDisplayName(displayName);
    setFieldError(error);
    if (!error) update.mutate(displayName.trim());
  }

  return (
    <Panel title="Profile">
      <KeyValueList
        items={[
          { label: 'E-mail', value: user.email },
          { label: 'Role', value: user.role },
          { label: 'Member since', value: formatDateTimeIst(user.createdAt) },
        ]}
      />
      <form noValidate onSubmit={onSubmit} className="mt-4 space-y-3 border-t border-line pt-4">
        {update.isError && <FormAlert message={describeError(update.error)} />}
        <TextField
          label="Display name"
          value={displayName}
          onChange={(e) => {
            setDisplayName(e.target.value);
            update.reset();
          }}
          error={fieldError}
        />
        <div className="flex items-center gap-3">
          <Button type="submit" variant="secondary" loading={update.isPending} disabled={unchanged}>
            Save
          </Button>
          {update.isSuccess && unchanged && (
            <span role="status" className="inline-flex items-center gap-1 text-up">
              <Check className="h-4 w-4" aria-hidden /> Saved
            </span>
          )}
        </div>
      </form>
      <p className="mt-4 border-t border-line pt-3 text-[12px] text-fg-muted">
        Changing your e-mail or password is not available yet (there is no e-mail service on this platform).
      </p>
    </Panel>
  );
}

function PreferencesPanel() {
  const confirmOrders = usePreferences((s) => s.confirmOrders);
  const defaultOrderType = usePreferences((s) => s.defaultOrderType);
  const set = usePreferences((s) => s.set);
  return (
    <Panel title="Trading preferences">
      <div className="space-y-4">
        <label className="flex items-start gap-2">
          <input
            type="checkbox"
            checked={confirmOrders}
            onChange={(e) => set({ confirmOrders: e.target.checked })}
            className="mt-0.5 accent-[#4c8dff]"
          />
          <span>
            Ask for confirmation before placing an order
            <span className="block text-[12px] text-fg-muted">Recommended. Cancelling an order always asks.</span>
          </span>
        </label>
        <div>
          <p className="mb-1 text-[11px] font-medium uppercase tracking-wider text-fg-muted">Default order type</p>
          <Segmented
            label="Default order type"
            value={defaultOrderType}
            onChange={(v) => set({ defaultOrderType: v })}
            options={[
              { value: 'LIMIT', label: 'Limit' },
              { value: 'MARKET', label: 'Market' },
            ]}
          />
        </div>
        <p className="text-[12px] text-fg-muted">Saved in this browser only.</p>
      </div>
    </Panel>
  );
}

function SessionPanel() {
  const logout = useLogout();
  const navigate = useNavigate();
  return (
    <Panel title="Session">
      <p className="mb-3 text-fg-muted">Signing out ends this session on this device.</p>
      <Button
        type="button"
        variant="secondary"
        loading={logout.isPending}
        onClick={() => logout.mutate(undefined, { onSettled: () => navigate('/login', { replace: true }) })}
      >
        <LogOut className="h-4 w-4" aria-hidden /> Sign out
      </Button>
    </Panel>
  );
}
