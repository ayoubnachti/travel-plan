import { navigationGroupsForRole, navigationLinksForRole } from './navigation';

describe('navigation', () => {
  it('should give travelers one group without a heading', () => {
    const groups = navigationGroupsForRole('TRAVELER');

    expect(groups).toHaveLength(1);
    expect(groups[0].heading).toBeNull();
    expect(groups[0].links.map((link) => link.label)).toEqual(['Browse', 'My trips', 'My profile']);
  });

  it('should group the manager links under Manage and My travel', () => {
    expect(
      navigationGroupsForRole('TRAVEL_MANAGER').map((group) => [
        group.heading,
        group.links.map((link) => link.path),
      ]),
    ).toEqual([
      ['Manage', ['/dashboard', '/travels', '/travelers', '/feedback']],
      ['My travel', ['/browse', '/my-trips', '/profile']],
    ]);
  });

  it('should add Reports, Users and Payment methods to the admin Manage group', () => {
    const [manage, myTravel] = navigationGroupsForRole('ADMIN');

    expect(manage.heading).toBe('Manage');
    expect(manage.links.map((link) => link.label)).toEqual([
      'Dashboard',
      'Travels',
      'Subscribers',
      'Feedback',
      'Reports',
      'Users',
      'Payment methods',
    ]);
    expect(myTravel.heading).toBe('My travel');
  });

  it('should keep the flat link order for every role', () => {
    expect(navigationLinksForRole('TRAVELER').map((link) => link.path)).toEqual([
      '/browse',
      '/my-trips',
      '/profile',
    ]);
    expect(navigationLinksForRole('ADMIN')).toHaveLength(10);
  });

  it('should give every link its own icon', () => {
    const icons = navigationLinksForRole('ADMIN').map((link) => link.icon);

    expect(new Set(icons).size).toBe(icons.length);
  });
});
