export interface Travel {
  id: string;
  title: string;
  description: string | null;
  startDate: string;
  endDate: string;
  durationDays: number | null;
  capacity: number;
  managerId: string;
  version: number;
  destinations: { id: string; name: string }[];
  activities: { id: string; type: string; name: string }[];
  accommodations: { id: string; type: string; name: string }[];
  transports: { id: string; type: string; name: string }[];
}

export interface ReassignTravelsRequest {
  fromManagerId: string;
  toManagerId: string;
}

export interface ReassignTravelsResponse {
  reassigned: number;
}
