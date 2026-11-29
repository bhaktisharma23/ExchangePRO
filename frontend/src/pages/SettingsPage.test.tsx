import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { SettingsPage } from './SettingsPage';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, json, mockFetchRoutes, testUser } from '@/test/fetchMock';
import { useAuthStore } from '@/stores/authStore';
import { usePreferences } from '@/stores/preferencesStore';

describe('SettingsPage', () => {
  it('updates the display name and the session user', async () => {
    useAuthStore.getState().setSession(authResponse());
    mockFetchRoutes({ 'PATCH /api/v1/users/me': json({ ...testUser, displayName: 'Asha K' }) });
    renderWithProviders(<SettingsPage />);
    const user = userEvent.setup();

    expect(screen.getByText('asha@example.com')).toBeInTheDocument();
    const input = screen.getByLabelText('Display name');
    await user.clear(input);
    await user.type(input, 'Asha K');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Saved')).toBeInTheDocument();
    expect(useAuthStore.getState().user?.displayName).toBe('Asha K');
  });

  it('changes trading preferences and remembers them in this browser', async () => {
    useAuthStore.getState().setSession(authResponse());
    usePreferences.getState().set({ confirmOrders: true, defaultOrderType: 'LIMIT' });
    renderWithProviders(<SettingsPage />);
    const user = userEvent.setup();

    await user.click(screen.getByRole('checkbox', { name: /Ask for confirmation/ }));
    await user.click(screen.getByRole('button', { name: 'Market' }));

    expect(usePreferences.getState()).toMatchObject({ confirmOrders: false, defaultOrderType: 'MARKET' });
    expect(JSON.parse(localStorage.getItem('exchangepro.preferences')!)).toEqual({
      confirmOrders: false,
      defaultOrderType: 'MARKET',
    });
    usePreferences.getState().set({ confirmOrders: true, defaultOrderType: 'LIMIT' });
  });
});
