declare module "virtual:downloads" {
  const files: Record<string, { size: number; sha256: string } | undefined>
  export default files
}
