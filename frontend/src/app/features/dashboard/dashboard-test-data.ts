import { AdminDashboard, ManagerDashboard, MonthIncome } from '../../core/stats/stats.models';

/** 2026-03 to 2027-02, with the given incomes and 0 elsewhere. Test data only. */
export function months(incomes: Record<string, number> = {}): MonthIncome[] {
  return Array.from({ length: 12 }, (_, index) => {
    const date = new Date(Date.UTC(2026, 2 + index, 1));
    const month = `${date.getUTCFullYear()}-${String(date.getUTCMonth() + 1).padStart(2, '0')}`;
    return { month, income: incomes[month] ?? 0 };
  });
}

export const MANAGER_DATA: ManagerDashboard = {
  totalIncome: 350,
  monthlyIncome: months({ '2026-12': 100, '2027-01': 50, '2027-02': 200 }),
  travelCount: 2,
  travelerCount: 2,
  travels: [
    {
      travelId: 'travel-2',
      title: 'Atlas spring',
      startDate: '2027-03-10',
      endDate: '2027-03-20',
      income: 200,
      averageRating: null,
      ratingCount: 0,
    },
    {
      travelId: 'travel-1',
      title: 'Desert new year',
      startDate: '2026-12-20',
      endDate: '2027-01-05',
      income: 150,
      averageRating: 4.5,
      ratingCount: 2,
    },
  ],
};

export const EMPTY_MANAGER_DATA: ManagerDashboard = {
  totalIncome: 0,
  monthlyIncome: months(),
  travelCount: 0,
  travelerCount: 0,
  travels: [],
};

export const ADMIN_DATA: AdminDashboard = {
  monthlyIncome: months({ '2026-04': 300, '2026-12': 100, '2027-01': 50, '2027-02': 200 }),
  travelCount: 5,
  managers: [
    {
      managerId: 'manager-1-aaaa',
      score: 85,
      income: 350,
      completedTrips: 1,
      averageRating: 4.5,
      ratingCount: 2,
      reportCount: 1,
      travelCount: 2,
    },
    {
      managerId: 'manager-2-bbbb',
      score: 55.7,
      income: 300,
      completedTrips: 1,
      averageRating: null,
      ratingCount: 0,
      reportCount: 2,
      travelCount: 3,
    },
  ],
  topTravels: [
    {
      travelId: 'travel-3',
      title: 'Coast week',
      managerId: 'manager-2-bbbb',
      income: 300,
      averageRating: 3,
      ratingCount: 1,
    },
    {
      travelId: 'travel-2',
      title: 'Atlas spring',
      managerId: 'manager-1-aaaa',
      income: 200,
      averageRating: null,
      ratingCount: 0,
    },
  ],
  recentTravels: [
    {
      travelId: 'travel-2',
      title: 'Atlas spring',
      managerId: 'manager-1-aaaa',
      startDate: '2027-03-10',
      endDate: '2027-03-20',
    },
  ],
};

export const EMPTY_ADMIN_DATA: AdminDashboard = {
  monthlyIncome: months(),
  travelCount: 0,
  managers: [],
  topTravels: [],
  recentTravels: [],
};
