import type { Metadata } from "next";
import { AccountOverview } from "@/components/auth/account-overview";
import { AuthGuard } from "@/components/auth/auth-guard";

export const metadata: Metadata = {
  title: "Account",
  description: "Your authenticated Tomato Live account overview.",
};

export default function AccountPage() {
  return (
    <AuthGuard>
      <AccountOverview />
    </AuthGuard>
  );
}
