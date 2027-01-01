import HuntPage, { huntMetadata } from "../HuntPage";

export const metadata = huntMetadata("mob");

export default function MobHuntPage() {
  return <HuntPage kind="mob" />;
}
