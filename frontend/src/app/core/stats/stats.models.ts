/**
 * Answers of GET /api/stats/managers/me and GET /api/stats/admin (L10, TP-108). Every income
 * covers the same last 12 UTC months, the current one included. Ratings, travelers and reports
 * count all time. Money is EUR.
 */

/** `month` is `YYYY-MM`. */
export interface MonthIncome {
  month: string;
  income: number;
}

export interface ManagerTravel {
  travelId: string;
  title: string;
  startDate: string;
  endDate: string;
  income: number;
  /** Null without ratings. */
  averageRating: number | null;
  ratingCount: number;
}

export interface ManagerDashboard {
  totalIncome: number;
  /** 12 months, oldest first. */
  monthlyIncome: MonthIncome[];
  travelCount: number;
  travelerCount: number;
  /** Latest start first. */
  travels: ManagerTravel[];
}

export interface ManagerRank {
  managerId: string;
  /** 0 to 100, one decimal. */
  score: number;
  income: number;
  completedTrips: number;
  averageRating: number | null;
  ratingCount: number;
  reportCount: number;
  travelCount: number;
}

export interface TopTravel {
  travelId: string;
  title: string;
  managerId: string;
  income: number;
  averageRating: number | null;
  ratingCount: number;
}

export interface RecentTravel {
  travelId: string;
  title: string;
  managerId: string;
  startDate: string;
  endDate: string;
}

export interface AdminDashboard {
  monthlyIncome: MonthIncome[];
  travelCount: number;
  /** Best score first. */
  managers: ManagerRank[];
  /** At most 5, best income first; travels without income are left out. */
  topTravels: TopTravel[];
  /** At most 10, latest start first. */
  recentTravels: RecentTravel[];
}
