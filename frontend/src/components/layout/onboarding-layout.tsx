import type { ReactNode } from "react";
import { SignOutButton } from "@/components/auth/sign-out-button";
import { Logo } from "@/components/layout/logo";
import { StepIndicator, type IndicatorStep } from "@/components/ui/step-indicator";
import { appConfig } from "@/config";

/** The minimal frame of onboarding: logo, step indicator, sign-out. Nothing from the app is rendered or fetched. */
export function OnboardingLayout({ title, subtitle, steps, current, children }: {
  title: ReactNode;
  subtitle?: ReactNode;
  steps?: readonly IndicatorStep[];
  current?: string;
  children: ReactNode;
}) {
  return (
    <div className="flex min-h-screen flex-col">
      <header className="flex items-center gap-4 border-b border-line bg-panel px-4 py-3 sm:px-6">
        <Logo to={appConfig.routes.home} />
        <span className="ml-auto"><SignOutButton /></span>
      </header>
      <main className="mx-auto w-full max-w-2xl flex-1 px-4 py-10 sm:px-6">
        {steps && current && <StepIndicator steps={steps} current={current} />}
        <h1 className="mt-8 text-3xl font-bold tracking-tight">{title}</h1>
        {subtitle && <p className="mt-3 text-muted">{subtitle}</p>}
        <div className="mt-8">{children}</div>
      </main>
    </div>
  );
}
