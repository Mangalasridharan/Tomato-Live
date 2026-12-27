import type { ReactNode } from "react";
import { AuthGuard } from "@/components/auth/auth-guard";
import { CartDrawer } from "@/components/customer/cart-drawer";

export default function CustomerLayout({ children }: { children: ReactNode }) {
  return (
    <AuthGuard>
      <div className="min-h-screen flex flex-col bg-background">
        {children}
        <CartDrawer />
      </div>
    </AuthGuard>
  );
}
