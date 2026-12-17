export interface Booking {
  id: string;
  travelId: string;
  userId: string;
  createdAt: string;
}

export interface AddBookingRequest {
  travelId: string;
  userId: string;
}
