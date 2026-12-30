export type BookingStatus = 'PENDING' | 'CONFIRMED' | 'CANCELLED';

export type PaidWith = 'PAYPAL' | 'CARD';

export interface Booking {
  id: string;
  travelId: string;
  /** `null` when the user was deleted (docs/contracts.md section 4). */
  userId: string | null;
  createdAt: string;
  status: BookingStatus;
  /** EUR. 0 when nothing was paid. */
  amountPaid: number;
  paidWith: PaidWith | null;
  paymentId: string | null;
  cancelledAt: string | null;
}

/** Booking's copy of the travel, as sent by `GET /api/bookings/me`. */
export interface MyTripTravel {
  title: string;
  startDate: string;
  endDate: string;
  managerId: string;
}

/** One row of `GET /api/bookings/me`. */
export interface MyTrip extends Booking {
  /** Already applies the 3-day rule: the web app never computes it. */
  canCancel: boolean;
  /** `null` while booking has no copy of the travel yet. */
  travel: MyTripTravel | null;
}

export interface AddBookingRequest {
  travelId: string;
  userId: string;
}

/** `POST /api/bookings` to subscribe myself. `paymentId` only when the travel is not free (L7). */
export interface SubscribeRequest {
  travelId: string;
  paymentId?: string;
}

/** `GET /api/bookings/places`. `placesLeft` is a hint, never below 0. */
export interface PlacesLeft {
  travelId: string;
  capacity: number;
  placesLeft: number;
}
