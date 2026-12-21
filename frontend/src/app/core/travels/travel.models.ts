export interface Travel {
  id: string;
  title: string;
  description: string | null;
  startDate: string;
  endDate: string;
  durationDays: number | null;
  capacity: number;
  price: number;
  managerId: string;
  version: number;
  destinations: { id: string; name: string }[];
  activities: { id: string; type: string; name: string }[];
  accommodations: { id: string; type: string; name: string }[];
  transports: { id: string; type: string; name: string }[];
}

export interface DestinationRequest {
  name: string;
}

export interface NamedTypeRequest {
  type: string;
  name: string;
}

export interface CreateTravelRequest {
  title: string;
  description: string | null;
  startDate: string;
  endDate: string;
  capacity: number;
  price: number;
  managerId?: string;
  destinations: DestinationRequest[];
  activities: NamedTypeRequest[];
  accommodations: NamedTypeRequest[];
  transports: NamedTypeRequest[];
}

export interface UpdateTravelRequest extends CreateTravelRequest {
  version: number;
}

export interface ReassignTravelsRequest {
  fromManagerId: string;
  toManagerId: string;
}

export interface ReassignTravelsResponse {
  reassigned: number;
}

export interface TravelPage {
  content: Travel[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}
