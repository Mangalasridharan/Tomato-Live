"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import {
  BENGALURU_LOCATIONS,
  type DeliveryLocationOption,
} from "@/lib/config";

const LOCATION_STORAGE_KEY = "tomato_live_location_v1";

interface LocationContextValue {
  location: DeliveryLocationOption;
  locations: readonly DeliveryLocationOption[];
  setLocationById: (id: string) => void;
}

const LocationContext = createContext<LocationContextValue | null>(null);

export function LocationProvider({ children }: { children: ReactNode }) {
  const [locationId, setLocationId] = useState<string>(BENGALURU_LOCATIONS[0].id);

  useEffect(() => {
    let active = true;
    queueMicrotask(() => {
      if (!active) return;
      try {
        const saved = window.localStorage.getItem(LOCATION_STORAGE_KEY);
        if (saved && BENGALURU_LOCATIONS.some((item) => item.id === saved)) {
          setLocationId(saved);
        }
      } catch {
        // Ignore storage access errors
      }
    });
    return () => {
      active = false;
    };
  }, []);

  const setLocationById = useCallback((id: string) => {
    if (!BENGALURU_LOCATIONS.some((item) => item.id === id)) return;
    setLocationId(id);
    try {
      window.localStorage.setItem(LOCATION_STORAGE_KEY, id);
    } catch {
      // Ignore storage access errors
    }
  }, []);

  const location = useMemo(
    () =>
      BENGALURU_LOCATIONS.find((item) => item.id === locationId) ??
      BENGALURU_LOCATIONS[0],
    [locationId]
  );

  const value = useMemo<LocationContextValue>(
    () => ({ location, locations: BENGALURU_LOCATIONS, setLocationById }),
    [location, setLocationById]
  );

  return (
    <LocationContext.Provider value={value}>
      {children}
    </LocationContext.Provider>
  );
}

export function useDeliveryLocation(): LocationContextValue {
  const context = useContext(LocationContext);
  if (!context) {
    throw new Error("useDeliveryLocation must be used within a LocationProvider");
  }
  return context;
}
