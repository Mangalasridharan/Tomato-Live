export const BENGALURU_LOCATIONS = [
  {
    id: "indiranagar",
    label: "Indiranagar",
    address: "100 Feet Road, Indiranagar, Bengaluru 560038",
    latitude: 12.9719,
    longitude: 77.6412,
  },
  {
    id: "koramangala",
    label: "Koramangala",
    address: "80 Feet Road, 4th Block, Koramangala, Bengaluru 560034",
    latitude: 12.9352,
    longitude: 77.6245,
  },
  {
    id: "hsr-layout",
    label: "HSR Layout",
    address: "27th Main Road, Sector 1, HSR Layout, Bengaluru 560102",
    latitude: 12.9121,
    longitude: 77.6446,
  },
  {
    id: "btm-layout",
    label: "BTM Layout",
    address: "16th Main Road, Stage 2, BTM Layout, Bengaluru 560076",
    latitude: 12.9166,
    longitude: 77.6101,
  },
] as const;

export type DeliveryLocationOption = (typeof BENGALURU_LOCATIONS)[number];
