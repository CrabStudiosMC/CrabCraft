import HuntPage, { huntMetadata } from "../HuntPage";

export const metadata = huntMetadata("block");

export default function BlockHuntPage() {
  return <HuntPage kind="block" />;
}
